package app.folio.pdf

import android.app.Application
import app.folio.pdf.data.Library
import app.folio.pdf.data.Settings
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader

class FolioApp : Application() {
    val library by lazy { Library(this) }
    val settings by lazy { Settings(this) }

    override fun onCreate() {
        super.onCreate()
        PDFBoxResourceLoader.init(this)
    }
}
