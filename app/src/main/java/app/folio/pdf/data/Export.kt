package app.folio.pdf.data

import android.app.Activity
import android.content.ClipData
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.os.CancellationSignal
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintDocumentInfo
import android.print.PrintManager
import android.provider.DocumentsContract
import android.provider.MediaStore
import androidx.core.content.FileProvider
import app.folio.pdf.pdf.Need
import app.folio.pdf.pdf.PdfEdit
import java.io.File
import java.io.IOException

/** Ways out of Folio: share sheet, printer, gallery, folders. */
object Export {
    private fun shared(context: Context) = File(context.cacheDir, "shared").apply { mkdirs() }

    fun clearOld(context: Context) {
        val old = System.currentTimeMillis() - 24 * 3600_000
        shared(context).listFiles()?.filter { it.lastModified() < old }?.forEach { it.deleteRecursively() }
    }

    fun copyForSharing(context: Context, file: File, name: String): Uri {
        val dir = File(shared(context), System.nanoTime().toString()).apply { mkdirs() }
        val copy = file.copyTo(File(dir, safe(name)))
        return FileProvider.getUriForFile(context, "app.folio.pdf.files", copy)
    }

    fun share(context: Context, uri: Uri) {
        val send = Intent(Intent.ACTION_SEND).setType("application/pdf").putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        send.clipData = ClipData.newRawUri(null, uri)
        context.startActivity(Intent.createChooser(send, null))
    }

    fun safe(name: String): String {
        val clean = name.replace(Regex("""[\\/:*?"<>|\u0000-\u001f]"""), "_").trim().trimStart('.').ifEmpty { "Document" }
        return if (clean.endsWith(".pdf", ignoreCase = true)) clean else "$clean.pdf"
    }

    /** An unlocked temporary copy for the print system, which cannot ask for passwords. */
    fun printable(context: Context, file: File, password: String?): File {
        val out = File(File(shared(context), "p${System.nanoTime()}").apply { mkdirs() }, "print.pdf")
        PdfEdit.read(file, password, Need.PRINT) { doc ->
            if (doc.isEncrypted) { doc.isAllSecurityToBeRemoved = true; PdfEdit.save(doc, out) } else file.copyTo(out)
        }
        return out
    }

    fun print(activity: Activity, file: File, name: String, pages: Int) {
        val adapter = object : PrintDocumentAdapter() {
            override fun onLayout(old: PrintAttributes?, new: PrintAttributes, cancel: CancellationSignal, callback: LayoutResultCallback, extras: Bundle?) {
                if (cancel.isCanceled) return callback.onLayoutCancelled()
                callback.onLayoutFinished(
                    PrintDocumentInfo.Builder(name).setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT).setPageCount(pages).build(), new != old,
                )
            }
            override fun onWrite(ranges: Array<out PageRange>, dest: ParcelFileDescriptor, cancel: CancellationSignal, callback: WriteResultCallback) {
                try {
                    file.inputStream().use { i -> ParcelFileDescriptor.AutoCloseOutputStream(dest).use { i.copyTo(it) } }
                    callback.onWriteFinished(arrayOf(PageRange.ALL_PAGES))
                } catch (e: IOException) { callback.onWriteFailed(e.message) }
            }
            override fun onFinish() { file.parentFile?.deleteRecursively() }
        }
        activity.getSystemService(PrintManager::class.java).print(name, adapter, null)
    }

    fun saveImage(context: Context, bitmap: Bitmap, album: String, name: String) {
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, name)
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/Folio/$album")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val r = context.contentResolver
        val uri = r.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: throw IOException("Could not save the picture")
        try {
            r.openOutputStream(uri)!!.use { bitmap.compress(Bitmap.CompressFormat.JPEG, 92, it) }
            r.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
        } catch (e: Exception) { r.delete(uri, null, null); throw e }
    }

    fun saveInFolder(context: Context, tree: Uri, file: File, name: String) {
        val r = context.contentResolver
        val folder = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        val target = DocumentsContract.createDocument(r, folder, "application/pdf", safe(name)) ?: throw IOException("Could not write to that folder")
        r.openOutputStream(target, "wt")!!.use { o -> file.inputStream().use { it.copyTo(o) } }
    }
}
