package com.cloudtube.app

import android.app.Application
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationManagerCompat
import com.cloudtube.app.download.Downloads
import com.cloudtube.app.potoken.PoTokenProviderImpl
import io.reactivex.rxjava3.plugins.RxJavaPlugins
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.localization.ContentCountry
import org.schabi.newpipe.extractor.localization.Localization
import org.schabi.newpipe.extractor.services.youtube.extractors.YoutubeStreamExtractor

class App : Application() {

    override fun onCreate() {
        super.onCreate()
        instance = this

        NewPipe.init(
            DownloaderImpl.init(),
            Localization("pt", "BR"),
            ContentCountry("BR")
        )
        YoutubeStreamExtractor.setPoTokenProvider(PoTokenProviderImpl)

        // Evita que erros "perdidos" do RxJava (WebView do poToken) fechem o app
        RxJavaPlugins.setErrorHandler { }

        val nm = NotificationManagerCompat.from(this)
        nm.createNotificationChannel(
            NotificationChannelCompat.Builder(CHANNEL_MUSIC, NotificationManagerCompat.IMPORTANCE_LOW)
                .setName("Música tocando")
                .setShowBadge(false)
                .build()
        )
        nm.createNotificationChannel(
            NotificationChannelCompat.Builder(CHANNEL_DOWNLOADS, NotificationManagerCompat.IMPORTANCE_LOW)
                .setName("Downloads")
                .setShowBadge(false)
                .build()
        )

        Downloads.init(this)
        com.cloudtube.app.data.Library.init(this)
        com.cloudtube.app.data.Taste.init(this)
    }

    companion object {
        const val CHANNEL_MUSIC = "music"
        const val CHANNEL_DOWNLOADS = "downloads"

        lateinit var instance: App
            private set
    }
}
