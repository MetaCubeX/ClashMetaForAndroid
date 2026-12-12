package com.github.kr328.clash

import com.github.kr328.clash.common.util.intent
import com.github.kr328.clash.common.util.setFileName
import com.github.kr328.clash.design.LogsDesign
import com.github.kr328.clash.design.model.LogFile
import com.github.kr328.clash.util.logsDir
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class LogsActivity : BaseActivity<LogsDesign>() {

    override suspend fun main() {
        val design = LogsDesign(this)

        setContentDesign(design)

        handleRequests(design, onEvent = {
            if (it == Event.ActivityStart) {
                design.patchLogs(withContext(Dispatchers.IO) { loadFiles() })
            }
        }) {
            when (it) {
                LogsDesign.Request.StartLogcat -> {
                    startActivity(LogcatActivity::class.intent)
                    finish()
                }
                LogsDesign.Request.DeleteAll -> {
                    if (design.requestDeleteAll()) {
                        withContext(Dispatchers.IO) {
                            logsDir.deleteRecursively()
                        }

                        events.trySend(Event.ActivityStart)
                    }
                }
                is LogsDesign.Request.OpenFile -> {
                    startActivity(LogcatActivity::class.intent.setFileName(it.file.fileName))
                }
            }
        }
    }

    private fun loadFiles(): List<LogFile> {
        val list = logsDir.listFiles().orEmpty()

        return list.mapNotNull { LogFile.parseFromFileName(it.name) }
    }
}