// Cutebot Bluetooth Low Energy (BLE) API for React Native
// Using react-native-ble-plx

import type { Device, Subscription } from 'react-native-ble-plx';

// ==========================================
// Strongly-Typed Telemetry Data Models
// ==========================================
export type CutebotTelemetry =
  | { type: 'distance'; cm: number }
  | { type: 'line'; code: number; description: string }
  | { type: 'accel'; x: number; y: number; z: number }
  | { type: 'light'; level: number }
  | { type: 'temp'; celsius: number }
  | { type: 'yaw'; degrees: number }
  | { type: 'mag'; x: number; y: number; z: number }
  | {
      type: 'all';
      distanceCm: number;
      lineCode: number;
      lineDescription: string;
      accelX: number;
      accelY: number;
      accelZ: number;
      lightLevel: number;
      temperatureCelsius: number;
    }
  | { type: 'zeroed' }
  | { type: 'pong' }
  | { type: 'raw'; text: string };

export interface CutebotTelemetryListener {
  onDistance?: (cm: number) => void;
  onLineStatus?: (code: number, description: string) => void;
  onAcceleration?: (x: number, y: number, z: number) => void;
  onLightLevel?: (level: number) => void;
  onTemperature?: (celsius: number) => void;
  onYaw?: (degrees: number) => void;
  onMagneticForce?: (x: number, y: number, z: number) => void;
  onAllTelemetry?: (all: Extract<CutebotTelemetry, { type: 'all' }>) => void;
  onZeroed?: () => void;
  onPong?: () => void;
  onRawTelemetry?: (raw: string) => void;
}

// Inline Base64 Encoders / Decoders for React Native
function base64ToUtf8(base64: string): string {
  const chars = 'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/=';
  let str = '';
  let buffer = 0,
    bits = 0;
  for (let i = 0; i < base64.length; i++) {
    const idx = chars.indexOf(base64.charAt(i));
    if (idx === -1) continue;
    buffer = (buffer << 6) | idx;
    bits += 6;
    if (bits >= 8) {
      bits -= 8;
      str += String.fromCharCode((buffer >> bits) & 0xff);
    }
  }
  return str;
}

function utf8ToBase64(str: string): string {
  const chars = 'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/=';
  let output = '';
  let buffer = 0,
    bits = 0;
  for (let i = 0; i < str.length; i++) {
    buffer = (buffer << 8) | str.charCodeAt(i);
    bits += 8;
    while (bits >= 6) {
      bits -= 6;
      output += chars.charAt((buffer >> bits) & 0x3f);
    }
  }
  if (bits > 0) {
    output += chars.charAt((buffer << (6 - bits)) & 0x3f);
    while (output.length % 4 !== 0) output += '=';
  }
  return output;
}

function clamp(value: number, minVal: number, maxVal: number): number {
  return Math.max(minVal, Math.min(maxVal, value));
}

// ==========================================
// Cutebot Controller Class
// ==========================================
export class CutebotController {
  public static readonly UART_SERVICE_UUID = '6e400001-b5a3-f393-e0a9-e50e24dcca9e';
  public static readonly UART_RX_CHAR_UUID = '6e400003-b5a3-f393-e0a9-e50e24dcca9e'; // Phone writes here
  public static readonly UART_TX_CHAR_UUID = '6e400002-b5a3-f393-e0a9-e50e24dcca9e'; // Phone receives notifications here

  public static readonly BROWNOUT_MESSAGE =
    'Robot may have experienced a battery brownout. Check AAA batteries!';
  public static readonly BROWNOUT_WINDOW_MS = 3000;
  private static readonly MAX_OTHER_QUEUE_SIZE = 16;

  private static lastUnexpectedDisconnectMs: number | null = null;

  private device: Device;
  private monitorSubscription: Subscription | null = null;
  private rxBuffer = '';

  // Throttler queue state
  private lastWriteTimeMs = 0;
  private pendingMotorCommand: string | null = null;
  private pendingOtherCommands: string[] = [];
  private preferOtherNext = false;
  private flushTimer: ReturnType<typeof setTimeout> | null = null;

  private _steeringTrim = 0;
  public throttleIntervalMs = 70;

  public onTelemetry?: (telemetry: CutebotTelemetry) => void;
  public telemetryListener?: CutebotTelemetryListener;
  public onBrownoutWarning?: (message: string) => void;

  constructor(device: Device) {
    this.device = device;
  }

  public get steeringTrim(): number {
    return this._steeringTrim;
  }

  public set steeringTrim(value: number) {
    this._steeringTrim = clamp(Math.round(value), -30, 30);
  }

  public static notifyDisconnected(intentional: boolean = false): void {
    CutebotController.lastUnexpectedDisconnectMs = intentional ? null : Date.now();
  }

  public static checkBrownoutOnReconnect(): boolean {
    const prev = CutebotController.lastUnexpectedDisconnectMs;
    CutebotController.lastUnexpectedDisconnectMs = null;
    if (prev === null) return false;
    return Date.now() - prev <= CutebotController.BROWNOUT_WINDOW_MS;
  }

  /**
   * Initializes the connection by discovering services and monitoring the TX characteristic.
   */
  public async init(): Promise<void> {
    if (CutebotController.checkBrownoutOnReconnect()) {
      this.onBrownoutWarning?.(CutebotController.BROWNOUT_MESSAGE);
    }

    await this.device.discoverAllServicesAndCharacteristics();

    // Subscribe to incoming indications/notifications on TX characteristic
    this.monitorSubscription = this.device.monitorCharacteristicForService(
      CutebotController.UART_SERVICE_UUID,
      CutebotController.UART_TX_CHAR_UUID,
      (error, characteristic) => {
        if (error) {
          console.error('[Cutebot BLE] Telemetry monitor error:', error);
          return;
        }
        if (!characteristic?.value) {
          return;
        }
        const chunk = base64ToUtf8(characteristic.value);
        console.log('[Cutebot BLE] Raw telemetry chunk received:', chunk);
        this.handleIncomingChunk(chunk);
      }
    );
  }

  /**
   * Cleanup telemetry subscription and throttler queue
   */
  public destroy(): void {
    this.clearCommandQueue();
    if (this.monitorSubscription) {
      this.monitorSubscription.remove();
      this.monitorSubscription = null;
    }
    this.rxBuffer = '';
  }

  /**
   * Reset incoming buffer and pending queue (e.g. on disconnect)
   */
  public resetBuffer(): void {
    this.rxBuffer = '';
    this.clearCommandQueue();
  }

  public clearCommandQueue(): void {
    if (this.flushTimer !== null) {
      clearTimeout(this.flushTimer);
      this.flushTimer = null;
    }
    this.pendingMotorCommand = null;
    this.pendingOtherCommands = [];
    this.preferOtherNext = false;
  }

  private handleIncomingChunk(chunk: string): void {
    this.rxBuffer += chunk;
    while (this.rxBuffer.includes('#')) {
      const hashIndex = this.rxBuffer.indexOf('#');
      const packet = this.rxBuffer.slice(0, hashIndex).trim();
      this.rxBuffer = this.rxBuffer.slice(hashIndex + 1);

      if (packet.length > 0) {
        const telemetry = this.parseTelemetryPacket(packet);
        console.log('[Cutebot BLE] Parsed telemetry packet:', telemetry);
        this.dispatchTelemetry(telemetry);
      }
    }
  }

  private describeLineCode(code: number): string {
    switch (code) {
      case 0:
        return 'White (0)';
      case 1:
        return 'Right Black (1)';
      case 2:
        return 'Left Black (2)';
      case 3:
        return 'Both Black (3)';
      default:
        return `Unknown (${code})`;
    }
  }

  private parseTelemetryPacket(packet: string): CutebotTelemetry {
    const clean = packet.trim();
    if (clean.startsWith('ALL:')) {
      const parts = clean.substring(4).split(',');
      const distanceCm = parseInt((parts[0] || '').trim(), 10) || 0;
      const lineCode = parseInt((parts[1] || '').trim(), 10) || 0;
      const accelX = parseInt((parts[2] || '').trim(), 10) || 0;
      const accelY = parseInt((parts[3] || '').trim(), 10) || 0;
      const accelZ = parseInt((parts[4] || '').trim(), 10) || 0;
      const lightLevel = parseInt((parts[5] || '').trim(), 10) || 0;
      const temperatureCelsius = parseInt((parts[6] || '').trim(), 10) || 0;
      return {
        type: 'all',
        distanceCm,
        lineCode,
        lineDescription: this.describeLineCode(lineCode),
        accelX,
        accelY,
        accelZ,
        lightLevel,
        temperatureCelsius,
      };
    } else if (clean.startsWith('DIST:')) {
      const cm = parseInt(clean.substring(5).trim(), 10) || 0;
      return { type: 'distance', cm };
    } else if (clean.startsWith('LINE:')) {
      const code = parseInt(clean.substring(5).trim(), 10) || 0;
      return { type: 'line', code, description: this.describeLineCode(code) };
    } else if (clean.startsWith('YAW:')) {
      const degrees = parseInt(clean.substring(4).trim(), 10) || 0;
      return { type: 'yaw', degrees };
    } else if (clean.startsWith('MAG:')) {
      const coords = clean.substring(4).split(',');
      const x = parseInt((coords[0] || '').trim(), 10) || 0;
      const y = parseInt((coords[1] || '').trim(), 10) || 0;
      const z = parseInt((coords[2] || '').trim(), 10) || 0;
      return { type: 'mag', x, y, z };
    } else if (clean.startsWith('ACCEL:')) {
      const coords = clean.substring(6).split(',');
      const x = parseInt((coords[0] || '').trim(), 10) || 0;
      const y = parseInt((coords[1] || '').trim(), 10) || 0;
      const z = parseInt((coords[2] || '').trim(), 10) || 0;
      return { type: 'accel', x, y, z };
    } else if (clean.startsWith('LIGHT:')) {
      const level = parseInt(clean.substring(6).trim(), 10) || 0;
      return { type: 'light', level };
    } else if (clean.startsWith('TEMP:')) {
      const celsius = parseInt(clean.substring(5).trim(), 10) || 0;
      return { type: 'temp', celsius };
    } else if (clean.startsWith('ZEROED')) {
      return { type: 'zeroed' };
    } else if (clean.startsWith('PONG')) {
      return { type: 'pong' };
    }
    return { type: 'raw', text: clean };
  }

  private dispatchTelemetry(telemetry: CutebotTelemetry): void {
    if (this.onTelemetry) {
      this.onTelemetry(telemetry);
    }
    const l = this.telemetryListener;
    if (!l) return;

    switch (telemetry.type) {
      case 'distance':
        l.onDistance?.(telemetry.cm);
        break;
      case 'line':
        l.onLineStatus?.(telemetry.code, telemetry.description);
        break;
      case 'accel':
        l.onAcceleration?.(telemetry.x, telemetry.y, telemetry.z);
        break;
      case 'light':
        l.onLightLevel?.(telemetry.level);
        break;
      case 'temp':
        l.onTemperature?.(telemetry.celsius);
        break;
      case 'yaw':
        l.onYaw?.(telemetry.degrees);
        break;
      case 'mag':
        l.onMagneticForce?.(telemetry.x, telemetry.y, telemetry.z);
        break;
      case 'all':
        l.onAllTelemetry?.(telemetry);
        break;
      case 'zeroed':
        l.onZeroed?.();
        break;
      case 'pong':
        l.onPong?.();
        break;
      case 'raw':
        l.onRawTelemetry?.(telemetry.text);
        break;
    }
  }

  private isMotorCommand(command: string): boolean {
    const commaIdx = command.indexOf(',');
    const cmd = (commaIdx < 0 ? command : command.slice(0, commaIdx)).trim();
    return (
      cmd === 'F' ||
      cmd === 'B' ||
      cmd === 'L' ||
      cmd === 'R' ||
      cmd === 'ML' ||
      cmd === 'MR' ||
      cmd === 'MS' ||
      cmd === 'AUTO_STRAIGHT'
    );
  }

  private async writeImmediate(command: string): Promise<void> {
    console.log('[Cutebot BLE] Transmitting:', command);
    const base64Payload = utf8ToBase64(`${command}#`);
    await this.device.writeCharacteristicWithoutResponseForService(
      CutebotController.UART_SERVICE_UUID,
      CutebotController.UART_RX_CHAR_UUID,
      base64Payload
    );
  }

  private scheduleFlush(delayMs: number): void {
    if (this.flushTimer !== null) return;
    const clampedDelay = Math.max(1, delayMs);
    this.flushTimer = setTimeout(() => {
      this.flushTimer = null;
      this.flushNextCommand();
    }, clampedDelay);
  }

  private flushNextCommand(): void {
    const hasMotor = this.pendingMotorCommand !== null;
    const hasOther = this.pendingOtherCommands.length > 0;
    if (!hasMotor && !hasOther) return;

    const sendOther = hasMotor && hasOther ? this.preferOtherNext : hasOther;
    let nextCmd: string;
    if (sendOther) {
      nextCmd = this.pendingOtherCommands.shift()!;
      this.preferOtherNext = false;
    } else {
      nextCmd = this.pendingMotorCommand!;
      this.pendingMotorCommand = null;
      this.preferOtherNext = true;
    }

    this.lastWriteTimeMs = Date.now();
    if (this.pendingMotorCommand !== null || this.pendingOtherCommands.length > 0) {
      this.scheduleFlush(this.throttleIntervalMs);
    }
    this.writeImmediate(nextCmd).catch((err) => {
      console.error('[Cutebot BLE] Queued write error:', err);
    });
  }

  /**
   * Sends a raw UTF-8 command to the robot terminated by '#' with automated queue throttling.
   * Emergency stop ('S') bypasses throttling immediately.
   */
  public async sendRawCommand(command: string): Promise<void> {
    const trimmed = command.trim();
    if (!trimmed) return;

    if (trimmed === 'S') {
      this.pendingMotorCommand = null;
      this.lastWriteTimeMs = Date.now();
      if (this.pendingOtherCommands.length === 0 && this.flushTimer !== null) {
        clearTimeout(this.flushTimer);
        this.flushTimer = null;
      }
      await this.writeImmediate('S');
      return;
    }

    const now = Date.now();
    const elapsed = now - this.lastWriteTimeMs;
    const hasBacklog = this.pendingMotorCommand !== null || this.pendingOtherCommands.length > 0;

    if (elapsed >= this.throttleIntervalMs && !hasBacklog) {
      this.lastWriteTimeMs = now;
      await this.writeImmediate(trimmed);
      return;
    }

    if (this.isMotorCommand(trimmed)) {
      this.pendingMotorCommand = trimmed;
    } else {
      if (!(trimmed.startsWith('?') && this.pendingOtherCommands.includes(trimmed))) {
        if (this.pendingOtherCommands.length >= CutebotController.MAX_OTHER_QUEUE_SIZE) {
          this.pendingOtherCommands.shift();
        }
        this.pendingOtherCommands.push(trimmed);
      }
    }
    this.scheduleFlush(this.throttleIntervalMs - elapsed);
  }

  // ==========================================
  // Movement Controls
  // ==========================================
  public moveForward(speed: number = 50): Promise<void> {
    if (this._steeringTrim !== 0) {
      const left = clamp(speed + this._steeringTrim, -100, 100);
      const right = clamp(speed - this._steeringTrim, -100, 100);
      return this.sendRawCommand(`MS,${left},${right}`);
    }
    return speed === 50 ? this.sendRawCommand('F') : this.sendRawCommand(`F,${speed}`);
  }

  public moveBackward(speed: number = 50): Promise<void> {
    if (this._steeringTrim !== 0) {
      const left = clamp(-speed - this._steeringTrim, -100, 100);
      const right = clamp(-speed + this._steeringTrim, -100, 100);
      return this.sendRawCommand(`MS,${left},${right}`);
    }
    return speed === 50 ? this.sendRawCommand('B') : this.sendRawCommand(`B,${speed}`);
  }

  public turnLeft(speed: number = 50): Promise<void> {
    return speed === 50 ? this.sendRawCommand('L') : this.sendRawCommand(`L,${speed}`);
  }

  public turnRight(speed: number = 50): Promise<void> {
    return speed === 50 ? this.sendRawCommand('R') : this.sendRawCommand(`R,${speed}`);
  }

  public stop(): Promise<void> {
    return this.sendRawCommand('S');
  }

  public setLeftMotor(speed: number): Promise<void> {
    return this.sendRawCommand(`ML,${speed}`);
  }

  public setRightMotor(speed: number): Promise<void> {
    return this.sendRawCommand(`MR,${speed}`);
  }

  public setMotorSpeeds(left: number, right: number): Promise<void> {
    return this.sendRawCommand(`MS,${left},${right}`);
  }

  // Heading stabilization & tare
  public tareHeading(): Promise<void> {
    return this.sendRawCommand('TARE');
  }

  public autoStraight(speed: number = 50): Promise<void> {
    return this.sendRawCommand(`AUTO_STRAIGHT,${speed}`);
  }

  // ==========================================
  // Headlights & Underglow (RGB: 0 to 255)
  // ==========================================
  public setHeadlights(r: number, g: number, b: number): Promise<void> {
    return this.sendRawCommand(`HL,${r},${g},${b}`);
  }

  public setLeftHeadlight(r: number, g: number, b: number): Promise<void> {
    return this.sendRawCommand(`HLL,${r},${g},${b}`);
  }

  public setRightHeadlight(r: number, g: number, b: number): Promise<void> {
    return this.sendRawCommand(`HLR,${r},${g},${b}`);
  }

  public turnLightsOff(): Promise<void> {
    return this.sendRawCommand('HO');
  }

  public setUnderglow(r: number, g: number, b: number): Promise<void> {
    return this.sendRawCommand(`UG,${r},${g},${b}`);
  }

  public setLeftUnderglow(r: number, g: number, b: number): Promise<void> {
    return this.sendRawCommand(`UGL,${r},${g},${b}`);
  }

  public setRightUnderglow(r: number, g: number, b: number): Promise<void> {
    return this.sendRawCommand(`UGR,${r},${g},${b}`);
  }

  public turnUnderglowOff(): Promise<void> {
    return this.sendRawCommand('UGO');
  }

  // ==========================================
  // Audio & Buzzer Controls
  // ==========================================
  public playHorn(): Promise<void> {
    return this.sendRawCommand('HORN');
  }

  public playBeep(): Promise<void> {
    return this.sendRawCommand('BEEP');
  }

  public playTone(frequency: number, durationMs: number): Promise<void> {
    return this.sendRawCommand(`TONE,${frequency},${durationMs}`);
  }

  public stopSound(): Promise<void> {
    return this.sendRawCommand('QUIET');
  }

  // ==========================================
  // micro:bit 5x5 Display Controls
  // ==========================================
  public displayText(text: string): Promise<void> {
    return this.sendRawCommand(`DISP,${text}`);
  }

  public displayIcon(iconName: string): Promise<void> {
    return this.sendRawCommand(`ICON,${iconName}`);
  }

  public clearDisplay(): Promise<void> {
    return this.sendRawCommand('CLS');
  }

  // ==========================================
  // Sensor Requests
  // ==========================================
  public requestAllTelemetry(): Promise<void> {
    return this.sendRawCommand('?ALL');
  }

  public requestDistance(): Promise<void> {
    return this.sendRawCommand('?DIST');
  }

  public requestLineStatus(): Promise<void> {
    return this.sendRawCommand('?LINE');
  }

  public requestYaw(): Promise<void> {
    return this.sendRawCommand('?YAW');
  }

  public requestMagneticForce(): Promise<void> {
    return this.sendRawCommand('?MAG');
  }

  public requestAcceleration(): Promise<void> {
    return this.sendRawCommand('?ACCEL');
  }

  public requestLightLevel(): Promise<void> {
    return this.sendRawCommand('?LIGHT');
  }

  public requestTemperature(): Promise<void> {
    return this.sendRawCommand('?TEMP');
  }

  // ==========================================
  // Diagnostics / Ping
  // ==========================================
  public ping(): Promise<void> {
    return this.sendRawCommand('PING');
  }
}
