package com.cloudtube.app

import android.app.Application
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
    }

    companion object {
        lateinit var instance: App
            private set
    }
}
