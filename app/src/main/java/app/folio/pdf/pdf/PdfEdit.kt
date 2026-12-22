package app.folio.pdf.pdf

import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.encryption.AccessPermission
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import com.tom_roush.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import java.io.File
import java.io.IOException

/** The author allowed reading but not this change; the owner password lifts that. */
class RestrictedPdfException : IOException("The author restricted changes to this PDF")

enum class Need(val allowed: (AccessPermission) -> Boolean) {
    READ({ true }),
    COPY({ it.canExtractContent() }),
    PRINT({ it.canPrint() }),
    ANNOTATE({ it.canModifyAnnotations() || it.canModify() }),
    FILL({ it.canFillInForm() || it.canModifyAnnotations() || it.canModify() }),
    PAGES({ it.canAssembleDocument() || it.canModify() }),
    MODIFY({ it.canModify() }),
    OWNER({ it.isOwnerPermission }),
}

/** Loads, changes and saves PDFs. Every operation reads one file and writes another. */
object PdfEdit {
    private const val IN_MEMORY = 48L * 1024 * 1024

    fun memory(near: File): MemoryUsageSetting =
        MemoryUsageSetting.setupMixed(IN_MEMORY).setTempDir(near.absoluteFile.parentFile)

    fun load(file: File, password: String?): PDDocument = try {
        PDDocument.load(file, password.orEmpty(), memory(file))
    } catch (e: InvalidPasswordException) {
        throw LockedPdfException()
    } catch (e: IOException) {
        throw UnreadablePdfException(e)
    }

    private fun PDDocument.allows(need: Need) =
        !isEncrypted || currentAccessPermission.isOwnerPermission || need.allowed(currentAccessPermission)

    fun <T> read(file: File, password: String?, need: Need = Need.READ, block: (PDDocument) -> T): T =
        load(file, password).use { doc ->
            if (!doc.allows(need)) throw RestrictedPdfException()
            block(doc)
        }

    /** Applies [block] and saves to [output], keeping the file's password if it had one. */
    fun <T> edit(input: File, output: File, password: String?, need: Need, block: (PDDocument) -> T): T =
        load(input, password).use { doc ->
            if (!doc.allows(need)) throw RestrictedPdfException()
            val result = block(doc)
            if (doc.isEncrypted) {
                val opensBlank = !password.isNullOrEmpty() && opensWithoutPassword(input)
                // What the file grants others, not what the owner password granted us.
                val permissions = AccessPermission(doc.encryption.permissions)
                protect(doc, password.orEmpty(), if (opensBlank) "" else password.orEmpty(), permissions)
            }
            save(doc, output)
            result
        }

    fun save(doc: PDDocument, output: File) {
        val part = File(output.absoluteFile.parentFile, output.name + ".part")
        try {
            doc.save(part)
            if (!part.renameTo(output)) throw IOException("Could not write ${output.name}")
        } finally {
            part.delete()
        }
    }

    private fun opensWithoutPassword(file: File) =
        try { load(file, null).close(); true } catch (e: LockedPdfException) { false }

    private fun protect(doc: PDDocument, owner: String, user: String, permissions: AccessPermission) {
        doc.protect(StandardProtectionPolicy(owner, user, permissions).apply {
            encryptionKeyLength = 256
            isPreferAES = true
        })
    }

    fun setPassword(input: File, output: File, password: String?, newPassword: String) {
        require(newPassword.isNotEmpty())
        load(input, password).use { doc ->
            if (!doc.allows(Need.OWNER)) throw RestrictedPdfException()
            protect(doc, newPassword, newPassword, AccessPermission())
            save(doc, output)
        }
    }

    /** Only works for someone who already holds the owner password. */
    fun removePassword(input: File, output: File, password: String?) {
        load(input, password).use { doc ->
            if (!doc.allows(Need.OWNER)) throw RestrictedPdfException()
            doc.isAllSecurityToBeRemoved = true
            save(doc, output)
        }
    }
}

val PDPage.geometry: PageGeometry
    get() = cropBox.let { PageGeometry.of(it.lowerLeftX, it.lowerLeftY, it.upperRightX, it.upperRightY, rotation) }
