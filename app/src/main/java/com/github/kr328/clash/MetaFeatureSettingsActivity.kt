package com.github.kr328.clash

import android.net.Uri
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import com.github.kr328.clash.core.Clash
import com.github.kr328.clash.design.MetaFeatureSettingsDesign
import com.github.kr328.clash.design.R
import com.github.kr328.clash.util.clashDir
import com.github.kr328.clash.util.withClash
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.Locale


class MetaFeatureSettingsActivity : BaseActivity<MetaFeatureSettingsDesign>() {
    private var unknownFormatDialog: AlertDialog? = null

    override fun onDestroy() {
        unknownFormatDialog?.dismiss()
        unknownFormatDialog = null
        super.onDestroy()
    }

    override suspend fun main() {
        val configuration = withClash { queryOverride(Clash.OverrideSlot.Persist) }
        var lastSavedSnapshot = configuration.toString()
        var resetRequested = false
        var updatingGeo = false

        suspend fun saveIfChanged() {
            if (resetRequested) return
            val currentSnapshot = configuration.toString()
            if (currentSnapshot == lastSavedSnapshot) return
            withClash {
                patchOverride(Clash.OverrideSlot.Persist, configuration)
            }
            lastSavedSnapshot = currentSnapshot
        }

        defer {
            saveIfChanged()
        }

        val ageKeyHandler = object : MetaFeatureSettingsDesign.AgeKeyHandler {
            override suspend fun genX25519KeyPair() = withClash { genX25519KeyPair() }
            override suspend fun genHybridKeyPair() = withClash { genHybridKeyPair() }
            override suspend fun veritySecretKeys(secretKeys: String) =
                withClash { veritySecretKeys(secretKeys) }
            override suspend fun toPublicKeys(secretKeys: String) =
                withClash { toPublicKeys(secretKeys) }
            override suspend fun verityPublicKeys(publicKeys: String) =
                withClash { verityPublicKeys(publicKeys) }
        }

        val design = MetaFeatureSettingsDesign(
            this,
            configuration,
            ageKeyHandler,
        )

        setContentDesign(design)

        while (isActive) {
            select<Unit> {
                events.onReceive {
                    when (it) {
                        Event.ActivityStop -> saveIfChanged()
                        else -> Unit
                    }
                }
                design.requests.onReceive {
                    when (it) {
                        MetaFeatureSettingsDesign.Request.ResetOverride -> {
                            if (design.requestResetConfirm()) {
                                resetRequested = true
                                defer {
                                    withClash {
                                        clearOverride(Clash.OverrideSlot.Persist)
                                    }
                                }
                                finish()
                            }
                        }
                        MetaFeatureSettingsDesign.Request.ImportGeoIp -> {
                            val uri = startActivityForResult(
                                ActivityResultContracts.GetContent(),
                                "*/*")
                            importGeoFile(uri, MetaFeatureSettingsDesign.Request.ImportGeoIp)
                        }
                        MetaFeatureSettingsDesign.Request.ImportGeoSite -> {
                            val uri = startActivityForResult(
                                ActivityResultContracts.GetContent(),
                                "*/*")
                            importGeoFile(uri, MetaFeatureSettingsDesign.Request.ImportGeoSite)
                        }
                        MetaFeatureSettingsDesign.Request.ImportCountry -> {
                            val uri = startActivityForResult(
                                ActivityResultContracts.GetContent(),
                                "*/*")
                            importGeoFile(uri, MetaFeatureSettingsDesign.Request.ImportCountry)
                        }
                        MetaFeatureSettingsDesign.Request.ImportASN -> {
                            val uri = startActivityForResult(
                                ActivityResultContracts.GetContent(),
                                "*/*")
                            importGeoFile(uri, MetaFeatureSettingsDesign.Request.ImportASN)
                        }
                        MetaFeatureSettingsDesign.Request.UpdateGeo -> {
                            if (!clashRunning) {
                                Toast.makeText(this@MetaFeatureSettingsActivity, R.string.core_not_running, Toast.LENGTH_SHORT).show()
                            } else if (!updatingGeo) {
                                updatingGeo = true
                                Toast.makeText(this@MetaFeatureSettingsActivity, R.string.updating_geo_databases, Toast.LENGTH_SHORT).show()
                                launch {
                                    try {
                                        withClash { updateGeoDatabases() }
                                        Toast.makeText(this@MetaFeatureSettingsActivity, R.string.update_geo_databases_success, Toast.LENGTH_SHORT).show()
                                    } catch (e: CancellationException) {
                                        throw e
                                    } catch (e: Exception) {
                                        Toast.makeText(
                                            this@MetaFeatureSettingsActivity,
                                            getString(R.string.update_geo_databases_failed, e.message ?: "unknown"),
                                            Toast.LENGTH_LONG
                                        ).show()
                                    } finally {
                                        updatingGeo = false
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private val validDatabaseExtensions = listOf(
        ".metadb", ".db", ".dat", ".mmdb"
    )

    private suspend fun importGeoFile(uri: Uri?, importType: MetaFeatureSettingsDesign.Request) {
        if (uri == null) return

        val displayName = try {
            withContext(Dispatchers.IO) {
                contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val columnIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (columnIndex != -1) cursor.getString(columnIndex) else null
                    } else {
                        null
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }

        if (displayName.isNullOrBlank()) {
            Toast.makeText(this, R.string.geofile_import_failed, Toast.LENGTH_LONG).show()
            return
        }

        val rawExt = displayName.substringAfterLast(".", "")
        val ext = if (rawExt.isNotEmpty()) ".${rawExt.lowercase(Locale.US)}" else ""

        if (!validDatabaseExtensions.contains(ext)) {
            if (!isFinishing && !isDestroyed) {
                unknownFormatDialog?.dismiss()
                val dialog = MaterialAlertDialogBuilder(this)
                    .setTitle(R.string.geofile_unknown_db_format)
                    .setMessage(
                        getString(
                            R.string.geofile_unknown_db_format_message,
                            validDatabaseExtensions.joinToString("/")
                        )
                    )
                    .setPositiveButton("OK") { _, _ -> }
                    .show()
                dialog.setOnDismissListener {
                    if (unknownFormatDialog === dialog) unknownFormatDialog = null
                }
                unknownFormatDialog = dialog
            }
            return
        }

        val outputFileName = when (importType) {
            MetaFeatureSettingsDesign.Request.ImportGeoIp -> "geoip$ext"
            MetaFeatureSettingsDesign.Request.ImportGeoSite -> "geosite$ext"
            MetaFeatureSettingsDesign.Request.ImportCountry -> "country$ext"
            MetaFeatureSettingsDesign.Request.ImportASN -> "ASN$ext"
            else -> return
        }

        try {
            withContext(Dispatchers.IO) {
                clashDir.mkdirs()
                val outputFile = File(clashDir, outputFileName)
                val tempFile = File(clashDir, "$outputFileName.tmp")
                try {
                    val input = contentResolver.openInputStream(uri)
                        ?: throw IOException("Unable to open selected file")
                    input.use { ins ->
                        FileOutputStream(tempFile).use { outs ->
                            ins.copyTo(outs)
                        }
                    }
                    if (!tempFile.renameTo(outputFile)) {
                        tempFile.copyTo(outputFile, overwrite = true)
                        tempFile.delete()
                    }
                } catch (e: Exception) {
                    tempFile.delete()
                    throw e
                }
            }
            Toast.makeText(this, getString(R.string.geofile_imported, displayName), Toast.LENGTH_LONG).show()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            Toast.makeText(this, R.string.geofile_import_failed, Toast.LENGTH_LONG).show()
        }
    }
}