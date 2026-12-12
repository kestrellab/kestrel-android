package com.samgoldsteinm.kestrellab.music

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.round
import kotlin.math.sin
import kotlin.math.sqrt

/** The built-in menu music, the same seven tracks as on the iPhone. Every one is made by the app: nothing is recorded or downloaded. */
enum class MenuTrack(val label: String, val detail: String) {
    Glass("Glass", "A bright open chord that slowly breathes."),
    Deep("Deep", "A low, dark drone with a slow tide underneath."),
    Warm("Warm", "Soft electric piano chords, unhurried."),
    Arcade("Arcade", "Chiptune arpeggios and a square-wave tune."),
    LoFi("Lo-fi", "Dusty piano chords, lazy drums and vinyl crackle."),
    Ambient("Ambient", "Starlit bells drifting over a quiet pad."),
    Synthwave("Synthwave", "Neon pads, a pulsing bass and gated drums."),
}

/**
 * Writes each track as a loop of whole bars whose last notes ring on into its start, so it has no seam. Mono, 44.1 kHz.
 * Follows the iPhone's MenuMusicSynth.swift note for note; Glass is Texel's original chord, with its slow swells
 * rounded so that they too meet at the loop's ends.
 */
object Synth {
    const val RATE = 44_100
    private const val TURN = 2 * PI

    /** Takes a second or two: away from the main thread. */
    fun render(track: MenuTrack): ShortArray {
        val loop = when (track) {
            MenuTrack.Glass -> glass()
            MenuTrack.Deep -> deep()
            MenuTrack.Warm -> warm()
            MenuTrack.Arcade -> arcade()
            MenuTrack.LoFi -> lofi()
            MenuTrack.Ambient -> ambient()
            MenuTrack.Synthwave -> synthwave()
        }
        // The same loudness for all, without letting peaks clip.
        var peak = 0.0
        var power = 0.0
        for (value in loop.samples) { peak = max(peak, abs(value)); power += value * value }
        val scale = if (peak > 0) min(0.045 / max(sqrt(power / loop.count), 1e-9), 0.4 / peak) else 0.0
        return ShortArray(loop.count) { (loop.samples[it] * scale * 32767).toInt().coerceIn(-32768, 32767).toShort() }
    }

    class Loop(val length: Double) {
        val samples = DoubleArray(round(length * RATE).toInt())
        val count get() = samples.size

        /** Adds a voice from `start`, past the end and round to the beginning. `voice` is given the time since it began. */
        inline fun add(start: Double, duration: Double, gain: Double = 1.0, voice: (Double) -> Double) {
            var at = Math.floorMod(round(start * RATE).toInt(), count)
            for (i in 0 until (duration * RATE).toInt()) {
                samples[at] += voice(i.toDouble() / RATE) * gain
                if (++at == count) at = 0
            }
        }

        /** A one-pole low-pass. It runs over the end first, so the start follows on from it. */
        fun lowPass(cutoff: Double) {
            val k = 1 - exp(-TURN * cutoff / RATE)
            var state = 0.0
            for (i in count - min(count, 4410) until count) state += (samples[i] - state) * k
            for (i in 0 until count) { state += (samples[i] - state) * k; samples[i] = state }
        }

        /** An echo that goes round with the loop; three passes let it settle. */
        fun echo(delay: Double, feedback: Double, mix: Double) {
            val d = (delay * RATE).toInt()
            if (d <= 0 || count <= d) return
            val dry = samples.copyOf()
            val wet = DoubleArray(count)
            repeat(3) {
                for (i in 0 until count) {
                    val back = if (i >= d) i - d else i - d + count
                    wet[i] = (dry[back] + wet[back]) * feedback
                }
            }
            for (i in 0 until count) samples[i] = dry[i] + wet[i] * mix
        }
    }

    /** Noise that is the same every time. */
    class Noise(private var state: UInt) {
        fun next(): Double {
            state = state * 1_664_525u + 1_013_904_223u
            return (state shr 8).toDouble() / (1 shl 23) - 1
        }
    }

    private fun hz(midi: Int) = 440 * 2.0.pow((midi - 69) / 12.0)
    private fun frac(x: Double) = x - floor(x)
    private fun sine(f: Double, t: Double) = sin(TURN * f * t)
    private fun square(f: Double, t: Double, duty: Double = 0.5) = if (frac(f * t) < duty) 1.0 else -1.0
    private fun triangle(f: Double, t: Double) = 4 * abs(frac(f * t) - 0.5) - 1
    private fun saw(f: Double, t: Double) = 2 * frac(f * t) - 1

    /** A short rise, a fall, and a fade once `hold` is over. */
    private fun envelope(t: Double, hold: Double, attack: Double = 0.005, decay: Double = 0.0, release: Double = 0.08): Double {
        val rise = if (attack > 0) min(1.0, t / attack) else 1.0
        val fall = if (decay > 0) exp(-t * decay) else 1.0
        val fade = if (t <= hold) 1.0 else max(0.0, 1 - (t - hold) / release)
        return rise * fall * fade
    }

    /** The nearest pitch that comes round whole over the loop, so a held tone meets itself. */
    private fun looped(f: Double, seconds: Double) = round(f * seconds) / seconds

    private fun epiano(f: Double, t: Double, decay: Double): Double {
        val body = sine(f, t) * exp(-t * decay)
        val tine = 0.25 * sine(2 * f, t) * exp(-t * decay * 2.5)
        return (body + tine) * (1 + 0.08 * sin(TURN * 4.5 * t))
    }

    // ---- Drums -----------------------------------------------------------------------------------------------------

    /** From 120 Hz down to 45. */
    private fun kick(loop: Loop, at: Double, gain: Double) = loop.add(at, 0.35, gain) { t ->
        sin(TURN * (45 * t + (75.0 / 18) * (1 - exp(-18 * t)))) * exp(-t * 9)
    }

    private fun snare(loop: Loop, at: Double, noise: Noise, gain: Double, decay: Double, tone: Double = 190.0) = loop.add(at, 0.3, gain) { t ->
        noise.next() * exp(-t * decay) * 0.8 + sine(tone, t) * exp(-t * 30) * 0.5
    }

    /** The difference between neighbours: only the bright part of the noise. */
    private fun hat(loop: Loop, at: Double, noise: Noise, gain: Double, decay: Double = 60.0) {
        var last = 0.0
        loop.add(at, 0.08, gain) { t ->
            val x = noise.next()
            val bright = x - last
            last = x
            bright * exp(-t * decay) * 0.5
        }
    }

    // ---- Tracks ----------------------------------------------------------------------------------------------------

    private class Voice(val pitch: Double, val swells: Int, val gain: Double = 1.0)

    private fun glass(): Loop {
        val seconds = 60.0
        val loop = Loop(seconds)
        // An open A major ninth.
        for (voice in listOf(Voice(110.0, 3), Voice(164.81, 4), Voice(220.0, 2), Voice(277.18, 6), Voice(329.63, 5), Voice(493.88, 7))) {
            val f = looped(voice.pitch, seconds)
            loop.add(0.0, seconds) { t -> sine(f, t) * (0.5 + 0.5 * sin(TURN * voice.swells * t / seconds)) }
        }
        return loop
    }

    private fun deep(): Loop {
        val seconds = 32.0
        val loop = Loop(seconds)
        for (voice in listOf(Voice(hz(38), 1, 1.0), Voice(hz(45), 2, 0.7), Voice(hz(50), 3, 0.55), Voice(hz(53), 4, 0.35), Voice(hz(57), 5, 0.25), Voice(hz(62), 7, 0.12))) {
            val f = looped(voice.pitch, seconds)
            val beat = looped(voice.pitch + 0.25, seconds)
            loop.add(0.0, seconds, voice.gain) { t -> (sine(f, t) + 0.5 * sine(beat, t)) * (0.55 - 0.45 * cos(TURN * voice.swells * t / seconds)) }
        }
        // The tide: soft noise that rises and falls every eight seconds.
        val noise = Noise(7u)
        var smooth = 0.0
        loop.add(0.0, seconds, 0.9) { t ->
            smooth += (noise.next() - smooth) * 0.01
            smooth * (0.5 - 0.5 * cos(TURN * t / 8))
        }
        return loop
    }

    /** Fmaj7, Em7, Dm7, Cmaj7 at 72 beats a minute, two bars each. */
    private fun warm(): Loop {
        val beat = 60.0 / 72
        val bar = beat * 4
        val loop = Loop(bar * 8)
        val chords = listOf(listOf(53, 57, 60, 64), listOf(52, 55, 59, 62), listOf(50, 53, 57, 60), listOf(48, 52, 55, 59))
        chords.forEachIndexed { index, chord ->
            val start = index * bar * 2
            for ((time, length, gain) in listOf(Triple(0.0, beat * 2.5, 1.0), Triple(beat * 2.5, beat * 1.5, 0.55), Triple(bar, beat * 2.5, 0.85), Triple(bar + beat * 2.5, beat * 1.5, 0.5))) {
                chord.forEachIndexed { voice, midi ->
                    val f = hz(midi)
                    loop.add(start + time + voice * 0.012, length + 0.4, gain * 0.5) { t -> epiano(f, t, 1.1) * envelope(t, length, attack = 0.004, release = 0.4) }
                }
            }
            val bass = hz(chord[0] - 12)
            for (half in 0..1) loop.add(start + half * bar, bar, 0.6) { t -> sine(bass, t) * envelope(t, bar - 0.2, attack = 0.01, decay = 0.7, release = 0.2) }
        }
        loop.lowPass(5000.0)
        return loop
    }

    /** A minor at 150 beats a minute: Am, F, C, G, two bars each, twice. In the tune 0 is a rest and -1 holds the note. */
    private fun arcade(): Loop {
        val beat = 60.0 / 150
        val bar = beat * 4
        val eighth = beat / 2
        val sixteenth = beat / 4
        val loop = Loop(bar * 16)
        val chords = listOf(listOf(57, 60, 64), listOf(53, 57, 60), listOf(48, 52, 55), listOf(55, 59, 62))
        val tune = listOf(
            listOf(69, -1, 72, -1, 76, -1, 74, 72, 71, -1, 69, -1, -1, -1, 64, -1),
            listOf(65, -1, 69, -1, 72, -1, 69, 72, 74, -1, 72, -1, -1, -1, 0, 0),
            listOf(67, -1, 72, -1, 76, -1, 79, -1, 77, 76, 74, -1, 72, -1, -1, -1),
            listOf(71, -1, 74, -1, 79, -1, 77, 76, 74, -1, -1, -1, 71, -1, 74, -1),
            listOf(76, -1, 74, 72, 76, -1, 81, -1, 79, -1, 76, -1, -1, -1, 72, 74),
            listOf(77, -1, 76, 74, 72, -1, 69, -1, 72, -1, -1, -1, 0, 0, 0, 0),
            listOf(76, -1, 79, -1, 84, -1, 83, 81, 79, -1, 76, -1, 72, -1, 76, -1),
            listOf(74, -1, -1, -1, 71, -1, 74, -1, 79, -1, -1, -1, 0, 0, 0, 0))
        val noise = Noise(99u)
        val order = intArrayOf(0, 1, 2, 1)
        tune.forEachIndexed { section, phrase ->
            val chord = chords[section % 4]
            val start = section * bar * 2
            for (step in 0 until 32) {
                val f = hz(chord[order[step % 4]] + 12 + if (step % 8 >= 4) 12 else 0)
                loop.add(start + step * sixteenth, sixteenth, 0.16) { t -> square(f, t, 0.25) * envelope(t, sixteenth - 0.01, attack = 0.002, decay = 9.0, release = 0.01) }
            }
            var step = 0
            while (step < phrase.size) {
                val midi = phrase[step]
                var length = 1
                while (step + length < phrase.size && phrase[step + length] == -1) length++
                if (midi > 0) {
                    val f = hz(midi)
                    val hold = length * eighth - 0.02
                    loop.add(start + step * eighth, hold + 0.03, 0.22) { t ->
                        val wobble = if (t > 0.15) 1 + 0.006 * sin(TURN * 6 * t) else 1.0
                        square(f * wobble, t) * envelope(t, hold, attack = 0.003, decay = 1.2, release = 0.03)
                    }
                }
                step += length
            }
            for (low in 0 until 16) {
                val f = hz(chord[0] - 24 + if (low % 2 == 1) 12 else 0)
                loop.add(start + low * eighth, eighth, 0.5) { t -> triangle(f, t) * envelope(t, eighth - 0.03, attack = 0.002, release = 0.03) }
            }
            for (count in 0 until 8) {
                val time = start + count * beat
                if (count % 2 == 0) kick(loop, time, 0.7) else snare(loop, time, noise, 0.35, decay = 25.0)
                hat(loop, time + eighth, noise, 0.35)
            }
        }
        return loop
    }

    /** Dm9, G13, Cmaj9, Am9 at 78 beats a minute, swung. */
    private fun lofi(): Loop {
        val beat = 60.0 / 78
        val bar = beat * 4
        val loop = Loop(bar * 8)
        val chords = listOf(listOf(50, 53, 57, 60, 64), listOf(43, 53, 57, 59, 64), listOf(48, 52, 55, 59, 62), listOf(45, 52, 55, 60, 59))
        val noise = Noise(2024u)
        val swing = beat * 0.58
        for (count in 0 until 8) {
            val chord = chords[count % 4]
            val start = count * bar
            chord.forEachIndexed { voice, midi ->
                val f = hz(midi)
                val at = start + voice * 0.018
                // Worn tape: the chord drifts a little in pitch.
                loop.add(at, bar + 0.6, 0.32) { t -> epiano(f * (1 + 0.004 * sin(TURN * 0.6 * t)), t, 0.55) * envelope(t, bar - 0.1, attack = 0.01, release = 0.6) }
                if (voice > 0) loop.add(at + beat * 2 + swing, beat * 1.2, 0.14) { t -> epiano(f, t, 1.4) * envelope(t, beat, release = 0.3) }
            }
            val bass = hz(chord[0] - 12)
            loop.add(start, beat * 2.4, 0.55) { t -> sine(bass, t) * envelope(t, beat * 2, attack = 0.01, decay = 0.5, release = 0.3) }
            loop.add(start + beat * 2 + swing, beat * 1.3, 0.45) { t -> sine(bass, t) * envelope(t, beat, attack = 0.01, decay = 0.8, release = 0.25) }
            kick(loop, start, 0.8)
            kick(loop, start + beat + swing, 0.55)
            snare(loop, start + beat, noise, 0.3, decay = 14.0, tone = 170.0)
            snare(loop, start + beat * 3, noise, 0.3, decay = 14.0, tone = 170.0)
            for (one in 0 until 4) {
                val time = start + one * beat
                hat(loop, time, noise, 0.22, 70.0)
                hat(loop, time + swing, noise, 0.14, 80.0)
            }
        }
        val hiss = Noise(31337u)
        loop.add(0.0, loop.length, 0.02) { hiss.next() }
        val pops = Noise(4242u)
        repeat(60) {
            val time = (pops.next() + 1) / 2 * loop.length
            val size = 0.05 + 0.1 * (pops.next() + 1) / 2
            val click = Noise((time * 1000).toInt().toUInt())
            loop.add(time, 0.004, size) { t -> click.next() * exp(-t * 900) }
        }
        loop.lowPass(2800.0)
        return loop
    }

    private fun ambient(): Loop {
        val seconds = 24.0
        val loop = Loop(seconds)
        for (voice in listOf(Voice(hz(48), 1), Voice(hz(55), 2), Voice(hz(62), 3), Voice(hz(64), 2), Voice(hz(71), 3), Voice(hz(74), 4))) {
            val f = looped(voice.pitch, seconds)
            val detuned = looped(voice.pitch * 1.003, seconds)
            loop.add(0.0, seconds, 0.35) { t -> (sine(f, t) + sine(detuned, t)) * (0.5 - 0.5 * cos(TURN * voice.swells * t / seconds)) }
        }
        // Bells on a pentatonic scale, at irregular times that are always the same ones.
        val scale = intArrayOf(72, 74, 76, 79, 81, 84, 86, 88)
        val dice = Noise(555u)
        var time = 0.4
        while (time < seconds) {
            val f = hz(scale[((dice.next() + 1) / 2 * scale.size).toInt() % scale.size])
            val gain = 0.18 + 0.12 * (dice.next() + 1) / 2
            loop.add(time, 3.5, gain) { t ->
                val fall = exp(-t * 1.3)
                sin(TURN * f * t + sine(f * 3.5, t) * 2.2 * fall) * fall * min(1.0, t / 0.003)
            }
            time += 0.9 + 1.6 * (dice.next() + 1) / 2
        }
        loop.echo(0.48, 0.42, 0.45)
        loop.lowPass(7000.0)
        return loop
    }

    /** Am, F, C, G at 100 beats a minute. */
    private fun synthwave(): Loop {
        val beat = 60.0 / 100
        val bar = beat * 4
        val eighth = beat / 2
        val sixteenth = beat / 4
        val loop = Loop(bar * 8)
        val chords = listOf(listOf(57, 60, 64), listOf(53, 57, 60), listOf(48, 52, 55), listOf(55, 59, 62))
        val noise = Noise(1984u)
        val order = intArrayOf(0, 1, 2, 1, 2, 0, 1, 2)
        for (count in 0 until 8) {
            val chord = chords[count % 4]
            val start = count * bar
            for (midi in chord) {
                val f = hz(midi)
                var smooth = 0.0
                loop.add(start, bar + 0.5, 0.16) { t ->
                    smooth += (saw(f * 0.997, t) + saw(f, t) + saw(f * 1.004, t) - smooth) * 0.06
                    smooth * envelope(t, bar, attack = 0.25, release = 0.5)
                }
            }
            for (step in 0 until 16) {
                val f = hz(chord[order[step % 8]] + 12)
                var smooth = 0.0
                loop.add(start + step * sixteenth, sixteenth * 1.5, 0.2) { t ->
                    smooth += (square(f, t, 0.4) - smooth) * 0.25
                    smooth * envelope(t, sixteenth, attack = 0.002, decay = 14.0, release = 0.04)
                }
            }
            for (step in 0 until 8) {
                val f = hz(chord[0] - 24 + if (step % 2 == 1) 12 else 0)
                var smooth = 0.0
                loop.add(start + step * eighth, eighth, 0.45) { t ->
                    smooth += (saw(f, t) - smooth) * 0.08
                    smooth * envelope(t, eighth - 0.03, attack = 0.003, decay = 3.0, release = 0.03)
                }
            }
            kick(loop, start, 0.9)
            kick(loop, start + beat * 2, 0.9)
            snare(loop, start + beat, noise, 0.35, decay = 7.0, tone = 200.0)
            snare(loop, start + beat * 3, noise, 0.35, decay = 7.0, tone = 200.0)
            for (step in 0 until 8) hat(loop, start + step * eighth, noise, if (step % 2 == 1) 0.3 else 0.18)
        }
        loop.echo(beat * 0.75, 0.3, 0.25)
        loop.lowPass(9000.0)
        return loop
    }
}
