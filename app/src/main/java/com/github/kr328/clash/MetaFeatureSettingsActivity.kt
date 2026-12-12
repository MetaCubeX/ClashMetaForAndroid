package com.github.kr328.clash

import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import com.github.kr328.clash.design.MetaFeatureSettingsDesign
import com.github.kr328.clash.design.MetaFeatureSettingsDesign.Request
import com.github.kr328.clash.design.R
import com.github.kr328.clash.util.clashDir
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

class MetaFeatureSettingsActivity : BaseActivity<MetaFeatureSettingsDesign>() {
    override suspend fun main() {
        val design = MetaFeatureSettingsDesign(this, editOverride())
        setContentDesign(design)

        handleRequests(design) {
            when (it) {
                Request.ResetOverride -> if (design.requestResetConfirm()) resetOverride()
                Request.ImportGeoIp -> importGeoFile("geoip")
                Request.ImportGeoSite -> importGeoFile("geosite")
                Request.ImportCountry -> importGeoFile("country")
                Request.ImportASN -> importGeoFile("ASN")
            }
        }
    }

    private val validDatabaseExtensions = listOf(
        ".metadb", ".db", ".dat", ".mmdb"
    )

    private suspend fun importGeoFile(baseName: String) {
        val uri = startActivityForResult(ActivityResultContracts.GetContent(), "*/*")
        val cursor = uri?.let { contentResolver.query(it, null, null, null, null, null) }
        cursor?.use {
            if (it.moveToFirst()) {
                val columnIndex = it.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val displayName: String =
                    if (columnIndex != -1) it.getString(columnIndex) else ""
                val ext = "." + displayName.substringAfterLast(".")

                if (!validDatabaseExtensions.contains(ext)) {
                    MaterialAlertDialogBuilder(this)
                        .setTitle(R.string.geofile_unknown_db_format)
                        .setMessage(getString(R.string.geofile_unknown_db_format_message,
                            validDatabaseExtensions.joinToString("/")))
                        .setPositiveButton("OK") { _, _ -> }
                        .show()
                    return
                }
                withContext(Dispatchers.IO) {
                    val outputFile = File(clashDir, "$baseName$ext")
                    contentResolver.openInputStream(uri).use { input ->
                        outputFile.outputStream().use { output -> input?.copyTo(output) }
                    }
                }
                Toast.makeText(this, getString(R.string.geofile_imported, displayName),
                    Toast.LENGTH_LONG).show()
                return
            }
        }
        Toast.makeText(this, R.string.geofile_import_failed, Toast.LENGTH_LONG).show()
    }
}