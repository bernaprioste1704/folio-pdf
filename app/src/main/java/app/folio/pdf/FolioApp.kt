package app.folio.pdf

import android.app.Application
import app.folio.pdf.data.Library
import app.folio.pdf.data.Settings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader

class FolioApp : Application() {
    val library by lazy { Library(this) }
    val settings by lazy { Settings(this) }

    /** For work that must finish even if its screen is closed. */
    val scope = CoroutineScope(SupervisorJob())

    override fun onCreate() {
        super.onCreate()
        PDFBoxResourceLoader.init(this)
    }
}
