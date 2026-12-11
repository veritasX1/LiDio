package io.github.veritasx1.lidio

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.ServerSocket
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/** Card 37c2cccc (R2): the recorder against a made-up station in this process (no net, nothing played). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RecorderTest {
    private fun meta(title: String): ByteArray {
        val raw = "StreamTitle='$title';".toByteArray()
        val n = (raw.size + 15) / 16
        return byteArrayOf(n.toByte()) + raw.copyOf(n * 16)
    }

    @Test fun icyIsSplitIntoSoundAndTitles() {
        val stream = ByteArrayOutputStream()
        listOf("Erster – Titel", "", "Zweiter – Titel").forEach { t ->
            stream.write(ByteArray(100) { 'A'.code.toByte() }); if (t.isEmpty()) stream.write(0) else stream.write(meta(t))
        }
        val sound = ByteArrayOutputStream(); val titles = mutableListOf<String>()
        RadioRecorder.readIcy(ByteArrayInputStream(stream.toByteArray()), 100, { b, n -> sound.write(b, 0, n) }, { titles += it }, AtomicBoolean(false))
        assertEquals(300, sound.size()); assertTrue(sound.toByteArray().all { it == 'A'.code.toByte() })
        assertEquals(listOf("Erster – Titel", "Zweiter – Titel"), titles)
    }

    @Test fun aRecordingKeepsTheStreamAndItsTitlesAndComesBackAfterABreak() {
        val server = ServerSocket(0)
        var calls = 0
        val agents = mutableListOf<String>()
        thread(isDaemon = true) {
            while (!server.isClosed) {
                val s = runCatching { server.accept() }.getOrNull() ?: break
                calls++
                val head = s.getInputStream().bufferedReader().let { r -> generateSequence { r.readLine()?.takeIf { it.isNotEmpty() } }.toList() }
                head.firstOrNull { it.startsWith("User-Agent:", true) }?.let { agents += it.substringAfter(':').trim() }
                val icy = head.any { it.equals("Icy-MetaData: 1", true) }
                runCatching {
                    s.getOutputStream().use { o ->
                        o.write(("HTTP/1.0 200 OK\r\nContent-Type: audio/mpeg\r\n" + (if (icy) "icy-metaint: 1000\r\n" else "") + "\r\n").toByteArray())
                        listOf("Erster – Titel", "Zweiter – Titel").forEach { t -> o.write(ByteArray(1000) { 'A'.code.toByte() }); if (icy) o.write(meta(t)); o.flush(); Thread.sleep(30) }
                    }
                }
                s.close()
            }
        }
        Radio.userAgent = "LiDio/test"
        val dir = Files.createTempDirectory("lidio-rec").toFile()
        val rec = Recording("s1", "Testwelle: Nord", "http://127.0.0.1:${server.localPort}/live", File(dir, "2026-12-10 16.00 - Testwelle Nord.part"))
        RadioRecorder.running["s1"] = rec
        val worker = thread { RadioRecorder.run(null, rec, "MP3", false) }
        val until = System.currentTimeMillis() + 15_000
        while (calls < 2 && System.currentTimeMillis() < until) Thread.sleep(50)
        RadioRecorder.stop("s1"); worker.join(15_000); server.close()
        assertTrue(rec.done); assertTrue(!RadioRecorder.isRecording("s1"))
        assertEquals("mp3", rec.file.extension)
        assertTrue(rec.file.readBytes().let { b -> b.size >= 2000 && b.all { it == 'A'.code.toByte() } })
        val side = JSONObject(rec.sidecar().readText())
        assertEquals("Erster – Titel", side.getJSONArray("titel").getJSONObject(0).getString("t"))
        assertTrue(side.getJSONArray("luecken").length() >= 1)
        assertEquals(setOf("LiDio/test"), agents.toSet())
        assertEquals("Testwelle Nord", RadioRecorder.clean("Testwelle: Nord"))
        assertEquals("ogg", RadioRecorder.kindOf("application/ogg; x", "http://x/y"))
        assertEquals("opus", RadioRecorder.kindOf(null, "http://x/live", "OPUS"))
    }
}

/** Card ab24312a (R3): songs one by one – the cut ones, adverts and songs already there are left out. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SplitterTest {
    @Test fun songsAreCutAtTheTitleChanges() {
        val dir = Files.createTempDirectory("lidio-split").toFile()
        val root = File(dir, "Radio-Mitschnitte")
        var now = 0L
        repeat(2) { run ->
            val rec = Recording("s", "Testwelle", "http://x", File(dir, "rec$run.part"), split = true)
            val sp = Splitter(rec, "mp3", root) { now }
            val a = ByteArray(100) { 'A'.code.toByte() }
            sp.write(a, 100)                                    // a song already running
            listOf("Band A - Eins", "Band B - Zwei", "Werbung", "Testwelle Plan B", "Nur ein Titel", "Band C - Drei").forEach { t -> sp.title(t); sp.write(a, 100); now += 90_000 }
            sp.finish(false)                                    // stopped in C
            if (run == 0) {
                // Michelle 10.12.: A is the first title after connecting – it was already running, so it is no whole song.
                assertEquals(listOf("Band B - Zwei.mp3"), sp.saved.map { it.name })
                val b = sp.saved.first().file!!.readBytes()
                assertTrue(String(b, 0, 3) == "ID3"); assertEquals("Band B", sp.saved.first().file!!.parentFile!!.name)
                assertEquals(listOf("Mitschnitte", "Band B"), sp.saved.first().folders)
            } else assertTrue(sp.saved.isEmpty())              // not twice
        }
        assertTrue(dir.walk().none { it.extension == "part" })
        assertEquals("Band A" to "Eins", RadioRecorder.splitSong("Band A - Eins"))
    }

    /** Michelle 11.12.: 1LIVE names itself in the middle of a song and then the song again – it stays whole; a station
     *  name before the next song cuts there, also when the recording stops after it. */
    @Test fun theStationsNameInASongDoesNotCutIt() {
        val dir = Files.createTempDirectory("lidio-split2").toFile()
        val root = File(dir, "Radio-Mitschnitte")
        var now = 0L
        val rec = Recording("s", "1LIVE", "http://x", File(dir, "r.part"), split = true)
        Splitter.pre = 0; Splitter.tail = 120
        val sp = Splitter(rec, "mp3", root) { now }
        fun play(n: Int) { repeat(n) { sp.write(ByteArray(1) { 'A'.code.toByte() }, 1); now += 1000L } }
        sp.title("1LIVE"); play(10)                                     // connected in the middle of something
        sp.title("Band B - Zwei"); play(120); sp.title("1LIVE"); play(5); sp.title("Band B - Zwei"); play(60)
        sp.title("1LIVE"); play(30)                                     // jingle after B
        sp.title("Band C - Drei"); play(200); sp.title("1LIVE"); play(150)
        sp.finish(false)                                                // stopped after C had ended
        assertEquals(listOf("Band B - Zwei.mp3", "Band C - Drei.mp3"), sp.saved.map { it.name })
        // B: 120 + 5 + 60 + the 30 before C; C: 200 + at most 120 after the station's name. The tags are the same length.
        assertEquals(215L - 320L, sp.saved[0].length() - sp.saved[1].length())
        // a station that names a song late: the new song starts [pre] seconds earlier
        Splitter.pre = 10
        val sp2 = Splitter(Recording("s", "1LIVE", "http://x", File(dir, "r2.part"), split = true), "mp3", File(dir, "M2")) { now }
        fun play2(n: Int) { repeat(n) { sp2.write(ByteArray(1), 1); now += 1000L } }
        sp2.title("Band X - Eins"); play2(30); sp2.title("Band D - Vier"); play2(100); sp2.title("Band E - Fünf"); play2(5); sp2.finish(false)
        assertEquals(110L, sp2.saved.single().length() - RadioRecorder.id3("Band D", "Vier", "Radio-Mitschnitte",
            "1LIVE · " + java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.ROOT).format(java.util.Date()), "Radio").size)
        assertTrue(dir.walk().none { it.extension == "part" })
    }
}

/** Card 37c2cccc: a planned recording that ended early is told; one stopped by hand or at its end is not. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FailureTest {
    @Test fun onlyAnEarlyEndOfAPlanIsTold() {
        val f = File(Files.createTempDirectory("lidio-f").toFile(), "2026-12-10 20.00 - Nachtclub.part")
        val now = System.currentTimeMillis()
        val plan = Recording("s", "NDR Info", "http://x", f, endsAt = now + 3_600_000)
        assertEquals("Aufnahme „Nachtclub“ fehlgeschlagen", RadioRecorder.failure(plan, now)?.first)
        plan.size = 1000
        assertTrue(RadioRecorder.failure(plan, now)!!.first.contains("unvollständig"))
        assertEquals(null, RadioRecorder.failure(plan, now + 3_600_000))          // at its end
        plan.byHand = true
        assertEquals(null, RadioRecorder.failure(plan, now))                      // stopped by hand
        assertEquals(null, RadioRecorder.failure(Recording("s", "X", "u", f), now))   // not planned
    }
}

/** Card 0ffe48fb: the wish list – what a wish wants, and that listening keeps only wished songs. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WishesTest {
    @Test fun aWishWantsItsSongs() {
        assertEquals(Wish("Adele", "Hello"), Wishes.parse("Adele - Hello"))
        assertEquals(Wish("Adele"), Wishes.parse("  Adele "))
        assertTrue(Wishes.matches(Wish("Adele"), "Adele feat. X", "Anything"))
        assertTrue(Wishes.matches(Wish("Adele", "Hello"), "Adele", "Hello (Radio Edit)"))
        assertTrue(!Wishes.matches(Wish("Adele", "Hello"), "Adele", "Hello Goodbye Song".replace("Hello ", "Hi ")))
        assertTrue(!Wishes.matches(Wish("Ade"), "Adele", "Hello"))
    }

    @Test fun listeningKeepsOnlyWishedSongs() {
        val dir = Files.createTempDirectory("lidio-wish").toFile()
        val heard = mutableListOf<String>()
        var now = 0L
        val rec = Recording("s", "Testwelle", "http://x", File(dir, "w.part"), split = true,
            want = { a, t -> Wishes.matches(Wish("Band B"), a, t) }, onSong = { a, t -> heard += "$a – $t" })
        val sp = Splitter(rec, "mp3", File(dir, "Radio-Mitschnitte")) { now }
        val a = ByteArray(10)
        listOf("Band A - Eins", "Band C - Drei", "Band B - Zwei", "Band A - Vier", "Band C - Fünf").forEach { t -> sp.title(t); sp.write(a, 10); now += 90_000 }
        sp.finish(false)
        assertEquals(listOf("Band B - Zwei.mp3"), sp.saved.map { it.name })
        assertEquals(listOf("Wunschliste", "Band B"), sp.saved.single().folders)      // card de5c53aa
        assertEquals(listOf("Band B – Zwei"), heard)
    }
}

/** Card b11efaae: the genre capture – which stations, and that its songs are filed and tagged by genre. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class GenreCaptureTest {
    private fun st(id: String, codec: String = "MP3", hls: Boolean = false) = Station(id, "Sender $id", "http://x/$id", codec = codec, hls = hls)

    @Test fun stationsTakeTurnsAndNoneTwice() {
        val picked = GenreCapture.pick(mapOf(
            "rock" to listOf(st("a"), st("b"), st("h", hls = true), st("c")),
            "80s" to listOf(st("b"), st("d"), st("o", codec = "OGG"))), 4)
        assertEquals(listOf("rock" to "a", "80s" to "b", "rock" to "c", "80s" to "d"), picked.map { it.first to it.second.id })
        assertEquals(2, GenreCapture.pick(mapOf("x" to listOf(st("a"), st("b"))), 6).size)
        assertEquals("Rock 2, 80er 1", GenreCapture.summary(mapOf("80er" to 1, "Rock" to 2)))
        // full-service stations last (Michelle 11.12.: SWR3/1LIVE as „rock“)
        val swr3 = Station("s", "SWR3", "http://x/s", codec = "MP3", tags = listOf("news", "pop", "rock"))
        assertEquals(listOf("a", "s"), GenreCapture.pick(mapOf("rock" to listOf(swr3, st("a"))), 2).map { it.second.id })
        assertTrue(GenreCapture.isGenre("80s") && GenreCapture.isGenre("classic rock") && GenreCapture.isGenre("jazz"))
        assertTrue(listOf("usa", "United States", "south-america", "western-europe", "news", "talk", "entretenimiento", "germany", "deutsch").none { GenreCapture.isGenre(it) })
    }

    @Test fun songsAreFiledByGenre() {
        val dir = Files.createTempDirectory("lidio-genre").toFile()
        val root = File(dir, "Radio-Mitschnitte")
        var now = 0L
        val rec = Recording("s", "Testwelle", "http://x", File(dir, "g.part"), split = true, genre = "Rock")
        val sp = Splitter(rec, "mp3", root) { now }
        val a = ByteArray(10)
        listOf("Band A - Eins", "Band B - Zwei", "Band C - Drei").forEach { t -> sp.title(t); sp.write(a, 10); now += 90_000 }
        sp.finish(false)
        val f = sp.saved.single()
        assertEquals(File(root, "Mitschnitte/Rock/Band B/Band B - Zwei.mp3"), f.file)
        assertEquals("Rock", RadioRecorder.genreOf(f))
        val bytes = String(f.file!!.readBytes(), Charsets.ISO_8859_1)          // byte for byte
        assertTrue(bytes.contains("TCON") && bytes.contains(String("Rock".toByteArray(Charsets.UTF_16LE), Charsets.ISO_8859_1)))
        // the same song from another genre's station is a double
        val rec2 = Recording("t", "Zweite", "http://y", File(dir, "h.part"), split = true, genre = "80er")
        val sp2 = Splitter(rec2, "mp3", root) { now }
        listOf("Band X - Y", "Band B - Zwei", "Band Z - Q").forEach { t -> sp2.title(t); sp2.write(a, 10); now += 90_000 }
        sp2.finish(false)
        assertTrue(sp2.saved.isEmpty())
        assertEquals(1, RadioRecorder.songFiles(root).size)
    }
}

/** Card de5c53aa (Olaf 11.12.): the old files inside the app move to the new place by themselves – titles along, nothing twice. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AblageTest {
    @Test fun oldFilesMoveAndNothingTwice() {
        val context = org.robolectric.RuntimeEnvironment.getApplication()
        val old = Ablage.oldFolder(context)
        val show = File(old, "Radio-Aufnahmen/Nachtclub").apply { mkdirs() }
        File(show, "2026-12-10 20.00 - Nachtclub.mp3").writeBytes(ByteArray(300))
        File(show, "2026-12-10 20.00 - Nachtclub.titel.json").writeText("{\"titel\":[]}")
        File(old, "Radio-Mitschnitte/Rock/Band A").apply { mkdirs() }.let { File(it, "Band A - Eins.mp3").writeBytes(ByteArray(100)) }
        File(old, "Radio-Mitschnitte/Band B").apply { mkdirs() }.let { File(it, "Band B - Zwei.mp3").writeBytes(ByteArray(50)) }
        File(old, "Radio-Aufnahmen/1LIVE").apply { mkdirs() }.let { File(it, "x.titel.json").writeText("{}") }
        // Michelle 11.12.: a recording ended with the app (an update) left its .part – it moves as „(unvollständig)“
        File(show, "2026-12-11 06.59 - Nachtclub.part").apply { writeBytes(byteArrayOf(0xFF.toByte(), 0xFB.toByte(), 0x90.toByte(), 0) + ByteArray(96)); setLastModified(System.currentTimeMillis() - 600_000) }
        File(show, "2026-12-11 06.59 - Nachtclub.stueck3.part").apply { writeBytes(ByteArray(9)); setLastModified(System.currentTimeMillis() - 600_000) }
        val root = Files.createTempDirectory("lidio-ablage").toFile()
        val to = FileAblage(root, "Music/LiDio")
        assertEquals(4, Ablage.moveOld(context, to))
        assertTrue(File(root, "Aufnahmen/Nachtclub/2026-12-11 06.59 - Nachtclub (unvollständig).mp3").isFile)
        assertTrue(File(root, "Aufnahmen/Nachtclub/2026-12-10 20.00 - Nachtclub.mp3").isFile)
        assertTrue(File(root, "Mitschnitte/Rock/Band A/Band A - Eins.mp3").isFile)
        assertTrue(File(root, "Mitschnitte/Band B/Band B - Zwei.mp3").isFile)
        assertTrue(RadioRecorder.titlesFile(context, "Nachtclub", "2026-12-10 20.00 - Nachtclub").isFile)
        assertTrue(!File(old, "Radio-Aufnahmen").exists() && !File(old, "Radio-Mitschnitte").exists())
        assertEquals(0, Ablage.moveOld(context, to))
        // a change of place: a file of the same name and size there already is not doubled; the old place is left empty
        val other = FileAblage(Files.createTempDirectory("lidio-ablage2").toFile(), "Anderswo")
        other.put(listOf("Mitschnitte", "Band B"), "Band B - Zwei.mp3", 50) { it.write(ByteArray(50)) }
        assertEquals(4 to 0, Ablage.move(context, to, other))
        assertEquals(1, other.list("Mitschnitte").count { it.name.startsWith("Band B") })
        assertEquals(0, Ablage.TOPS.sumOf { to.list(it).size })
        assertEquals(4, Ablage.TOPS.sumOf { other.list(it).size })
        // a new name when one of another size is there
        val s = other.put(listOf("Mitschnitte", "Band B"), "Band B - Zwei.mp3", 70, same = true) { it.write(ByteArray(70)) }
        assertEquals("Band B - Zwei (2).mp3", s.name)
        assertTrue(other.delete(s))
    }
}
