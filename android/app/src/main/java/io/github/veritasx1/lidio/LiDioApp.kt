package io.github.veritasx1.lidio

import android.app.Application
import io.github.veritasx1.lidio.i18n.I18n

/** Sets the language before any screen, service or widget builds its texts. */
class LiDioApp : Application() {
    override fun onCreate() {
        super.onCreate()
        I18n.init(this)
        Lader.app = this   // card 7817570f: the Lader follows its jobs itself
        LoaderUpdate.daily(this)
        // Card 66bd0f1b: which titles from the internet are on this phone must be known from the start – before, only the
        // "Aus dem Netz" screen read the list, so after a restart loaded titles showed the cloud and streamed again.
        WebDownloads.load(this)
        // Card de5c53aa (Olaf 11.12.): what was recorded inside the app moves to Music/LiDio (or the chosen folder) by itself.
        val app = this
        if (android.os.Build.FINGERPRINT != "robolectric") Thread({
            val n = runCatching { Ablage.moveOld(app) }.getOrDefault(0)
            if (n > 0) Ablage.tell(app, (if (n == 1) io.github.veritasx1.lidio.i18n.tr("1 Datei nach {ort} verschoben", "ort" to Ablage.current(app).label)
                else io.github.veritasx1.lidio.i18n.tr("{n} Dateien nach {ort} verschoben", "n" to n, "ort" to Ablage.current(app).label)),
                io.github.veritasx1.lidio.i18n.tr("Aufnahmen und Mitschnitte liegen jetzt in {ort} – auch für andere Apps sichtbar.", "ort" to Ablage.current(app).label))
        }, "Aufnahmen umziehen").start()
    }
}
