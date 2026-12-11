package com.example.cutebotandroidsample

import android.bluetooth.BluetoothGatt
import java.util.concurrent.Executors

/**
 * Standard 8-bit Musical Note Frequencies (in Hz) for Chiptune Audio Synthesis.
 * Inspired by tdcolvin/ChipTune note definitions.
 */
object NoteFrequencies {
    const val REST = 0
    const val NOTE_C3 = 131
    const val NOTE_D3 = 147
    const val NOTE_E3 = 165
    const val NOTE_F3 = 175
    const val NOTE_G3 = 196
    const val NOTE_A3 = 220
    const val NOTE_B3 = 247

    const val NOTE_C4 = 262
    const val NOTE_D4 = 294
    const val NOTE_E4 = 330
    const val NOTE_F4 = 349
    const val NOTE_G4 = 392
    const val NOTE_A4 = 440
    const val NOTE_B4 = 494

    const val NOTE_C5 = 523
    const val NOTE_D5 = 587
    const val NOTE_E5 = 659
    const val NOTE_F5 = 698
    const val NOTE_G5 = 784
    const val NOTE_A5 = 880
    const val NOTE_B5 = 988
}

data class ChiptuneNote(val frequency: Int, val durationMs: Int)

/**
 * Pre-defined 8-bit Chiptune Melodies & F1 Sound Effects.
 */
object ChiptuneMelodies {

    // Iconic Tetris (Korobeiniki) A-Theme melody snippet
    val TETRIS_THEME = listOf(
        ChiptuneNote(NoteFrequencies.NOTE_E5, 250),
        ChiptuneNote(NoteFrequencies.NOTE_B4, 125),
        ChiptuneNote(NoteFrequencies.NOTE_C5, 125),
        ChiptuneNote(NoteFrequencies.NOTE_D5, 250),
        ChiptuneNote(NoteFrequencies.NOTE_C5, 125),
        ChiptuneNote(NoteFrequencies.NOTE_B4, 125),
        ChiptuneNote(NoteFrequencies.NOTE_A4, 250),
        ChiptuneNote(NoteFrequencies.NOTE_A4, 125),
        ChiptuneNote(NoteFrequencies.NOTE_C5, 125),
        ChiptuneNote(NoteFrequencies.NOTE_E5, 250),
        ChiptuneNote(NoteFrequencies.NOTE_D5, 125),
        ChiptuneNote(NoteFrequencies.NOTE_C5, 125),
        ChiptuneNote(NoteFrequencies.NOTE_B4, 375),
        ChiptuneNote(NoteFrequencies.NOTE_C5, 125),
        ChiptuneNote(NoteFrequencies.NOTE_D5, 250),
        ChiptuneNote(NoteFrequencies.NOTE_E5, 250),
        ChiptuneNote(NoteFrequencies.NOTE_C5, 250),
        ChiptuneNote(NoteFrequencies.NOTE_A4, 250),
        ChiptuneNote(NoteFrequencies.NOTE_A4, 250)
    )

    // F1 5-Red-Lights Race Start Sequence: Beep... Beep... Beep... GO!
    val F1_RACE_START = listOf(
        ChiptuneNote(NoteFrequencies.NOTE_A4, 180),
        ChiptuneNote(NoteFrequencies.REST, 250),
        ChiptuneNote(NoteFrequencies.NOTE_A4, 180),
        ChiptuneNote(NoteFrequencies.REST, 250),
        ChiptuneNote(NoteFrequencies.NOTE_A4, 180),
        ChiptuneNote(NoteFrequencies.REST, 250),
        ChiptuneNote(NoteFrequencies.NOTE_A5, 500) // GO! High A
    )

    // Victory Lap Fanfare
    val VICTORY_FANFARE = listOf(
        ChiptuneNote(NoteFrequencies.NOTE_G4, 120),
        ChiptuneNote(NoteFrequencies.NOTE_C5, 120),
        ChiptuneNote(NoteFrequencies.NOTE_E5, 120),
        ChiptuneNote(NoteFrequencies.NOTE_G5, 350)
    )
}

/**
 * Background Executor for non-blocking Chiptune playback over micro:bit BLE commands.
 */
class CutebotChiptunePlayer {
    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "CutebotChiptunePlayerThread").apply { isDaemon = true }
    }
    @Volatile
    private var isPlaying = false

    fun playMelody(gatt: BluetoothGatt?, notes: List<ChiptuneNote>) {
        stop()
        isPlaying = true
        executor.execute {
            for (note in notes) {
                if (!isPlaying) break
                if (note.frequency > 0) {
                    CutebotController.playTone(gatt, note.frequency, note.durationMs)
                } else {
                    CutebotController.stopSound(gatt)
                }
                try {
                    Thread.sleep(note.durationMs.toLong() + 20L)
                } catch (_: InterruptedException) {
                    break
                }
            }
            isPlaying = false
        }
    }

    fun stop() {
        isPlaying = false
    }
}
