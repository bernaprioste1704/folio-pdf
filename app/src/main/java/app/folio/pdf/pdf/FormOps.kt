package app.folio.pdf.pdf

import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDResources
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDCheckBox
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDChoice
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDField
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDRadioButton
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDTextField
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDVariableText
import java.io.File

enum class FieldKind { TEXT, CHECK, RADIO, CHOICE }

/** One tappable spot of a form. [option] is what a radio button stands for. */
data class FormSpot(
    val page: Int, val box: Box, val name: String, val label: String, val kind: FieldKind,
    val value: String, val options: List<String>, val option: String?, val multiline: Boolean, val maxLength: Int?,
)

object FormOps {
    const val ON = "On"
    const val OFF = "Off"

    fun list(doc: PDDocument): List<FormSpot> {
        val form = doc.documentCatalog.getAcroForm(null) ?: return emptyList()
        val pages = java.util.IdentityHashMap<Any, Int>()
        doc.pages.forEachIndexed { i, p ->
            (p.cosObject.getDictionaryObject(COSName.ANNOTS) as? com.tom_roush.pdfbox.cos.COSArray)
                ?.let { a -> for (k in 0 until a.size()) a.getObject(k)?.let { pages[it] = i } }
        }
        return form.fieldTree.flatMap { field -> runCatching { spots(doc, field, pages) }.getOrDefault(emptyList()) }
    }

    private fun spots(doc: PDDocument, f: PDField, pages: Map<Any, Int>): List<FormSpot> {
        if (f.isReadOnly) return emptyList()
        val kind = when (f) {
            is PDTextField -> if (f.isPassword || f.isFileSelect) return emptyList() else FieldKind.TEXT
            is PDCheckBox -> FieldKind.CHECK
            is PDRadioButton -> FieldKind.RADIO
            is PDChoice -> FieldKind.CHOICE
            else -> return emptyList()
        }
        val value = when (f) {
            is PDCheckBox -> if (f.isChecked) ON else OFF
            is PDChoice -> f.value.firstOrNull().orEmpty().let { v ->
                f.optionsDisplayValues.getOrNull(f.optionsExportValues.indexOf(v)) ?: v
            }
            else -> f.valueAsString.orEmpty()
        }
        return f.widgets.mapNotNull { w ->
            val page = pages[w.cosObject] ?: return@mapNotNull null
            val r = w.rectangle ?: return@mapNotNull null
            if (w.isHidden || r.width < 1 || r.height < 1) return@mapNotNull null
            FormSpot(
                page,
                doc.getPage(page).geometry.toDisplay(r.lowerLeftX, r.lowerLeftY, r.upperRightX, r.upperRightY),
                f.fullyQualifiedName,
                f.alternateFieldName?.takeIf { it.isNotBlank() } ?: f.partialName.orEmpty(),
                kind, value,
                if (f is PDChoice) f.optionsDisplayValues else emptyList(),
                if (f is PDRadioButton) w.appearance?.normalAppearance?.takeIf { it.isSubDictionary }
                    ?.subDictionary?.keys?.map { it.name }?.firstOrNull { it != OFF } else null,
                f is PDTextField && f.isMultiline,
                (f as? PDTextField)?.maxLen?.takeIf { it > 0 },
            )
        }
    }

    fun fill(input: File, output: File, password: String?, name: String, value: String) =
        PdfEdit.edit(input, output, password, Need.FILL) { doc ->
            val form = doc.documentCatalog.getAcroForm(null) ?: error("No form")
            // An XFA copy of the form would override what is typed here in some apps.
            if (form.hasXFA()) form.xfa = null
            when (val f = form.getField(name) ?: error("No field $name")) {
                is PDCheckBox -> if (value == ON) f.check() else f.unCheck()
                is PDRadioButton -> setRadio(f, value)
                is PDChoice -> {
                    val i = f.optionsDisplayValues.indexOf(value)
                    f.withFont(doc) { f.setValue(f.optionsExportValues.getOrNull(i) ?: value) }
                }
                is PDTextField -> f.withFont(doc) { f.value = value }
                else -> error("Unsupported field")
            }
        }

    private fun setRadio(f: PDRadioButton, state: String) {
        // Set by appearance state, which is unique per button even when export values repeat.
        f.cosObject.setItem(COSName.V, COSName.getPDFName(state))
        for (w in f.widgets) {
            val states = w.appearance?.normalAppearance?.takeIf { it.isSubDictionary }?.subDictionary?.keys?.map { it.name }.orEmpty()
            w.setAppearanceState(if (state in states) state else OFF)
        }
    }

    /** Sets a value; if the form's own font lacks a letter, switches the field to one that has it. */
    private fun PDVariableText.withFont(doc: PDDocument, set: () -> Unit) {
        try {
            set()
        } catch (e: Exception) {
            val form = acroForm
            val res = form.defaultResources ?: PDResources().also { form.defaultResources = it }
            val key = res.add(Fonts.load(doc, subset = false))
            val size = Regex("""([\d.]+)\s+Tf""").find(defaultAppearance.orEmpty())?.groupValues?.get(1) ?: "0"
            defaultAppearance = "/${key.name} $size Tf 0 g"
            for (w in widgets) if (w.cosObject !== cosObject) w.cosObject.removeItem(COSName.DA)
            set()
        }
    }
}
