package app.dotpdf

import android.app.Application
import android.content.SharedPreferences
import app.dotpdf.data.Library
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader

class DotApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        PDFBoxResourceLoader.init(applicationContext)
        library = Library(this)
        prefs = getSharedPreferences("dot", MODE_PRIVATE)
    }

    companion object {
        lateinit var library: Library
            private set
        lateinit var prefs: SharedPreferences
            private set
    }
}
