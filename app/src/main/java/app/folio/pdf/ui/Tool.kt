package app.folio.pdf.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.CallSplit
import androidx.compose.material.icons.automirrored.outlined.MergeType
import androidx.compose.material.icons.outlined.*
import androidx.compose.ui.graphics.vector.ImageVector

/** Everything Folio can do to a document. [NEW] ones start from something other than one PDF. */
enum class Tool(val label: String, val hint: String, val icon: ImageVector, val group: Group) {
    MARK("Mark up", "Highlight, draw, write", Icons.Outlined.BorderColor, Group.EDIT),
    SIGN("Sign", "Add your signature", Icons.Outlined.Draw, Group.EDIT),
    FORM("Fill in form", "Tap the fields", Icons.Outlined.EditNote, Group.EDIT),
    PAGES("Organise pages", "Move, turn, delete", Icons.Outlined.GridView, Group.EDIT),
    MERGE("Merge", "Join several PDFs", Icons.AutoMirrored.Outlined.MergeType, Group.NEW),
    SPLIT("Split", "One PDF into several", Icons.AutoMirrored.Outlined.CallSplit, Group.FINISH),
    SCAN("Scan", "Paper to PDF", Icons.Outlined.DocumentScanner, Group.NEW),
    FROM_IMAGES("Photos to PDF", "One page per photo", Icons.Outlined.AddPhotoAlternate, Group.NEW),
    TO_IMAGES("PDF to photos", "Save pages as JPG", Icons.Outlined.PhotoLibrary, Group.FINISH),
    OCR("Recognise text", "Make scans searchable", Icons.Outlined.ManageSearch, Group.FINISH),
    COMPRESS("Compress", "Make the file smaller", Icons.Outlined.Compress, Group.FINISH),
    PASSWORD("Password", "Add or remove", Icons.Outlined.Lock, Group.FINISH),
    WATERMARK("Watermark", "Text across each page", Icons.Outlined.BrandingWatermark, Group.FINISH),
    NUMBERS("Page numbers", "On every page", Icons.Outlined.FormatListNumbered, Group.FINISH),
    PRINT("Print", "To any printer", Icons.Outlined.Print, Group.FINISH),
    ;

    enum class Group(val label: String) { NEW("Make a PDF"), EDIT("Edit"), FINISH("Change and convert") }
}
