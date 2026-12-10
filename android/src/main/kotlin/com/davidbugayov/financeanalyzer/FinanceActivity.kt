package com.davidbugayov.financeanalyzer

import android.app.KeyguardManager
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import java.io.IOException
import java.text.NumberFormat
import java.time.LocalDate
import java.time.YearMonth
import java.util.Locale

class FinanceActivity : ComponentActivity() {
    internal lateinit var data: FinanceData
        private set
    internal val hasData get() = ::data.isInitialized
    internal lateinit var forms: FinanceForms
        private set
    internal var loadFailed = false
        private set
    internal var unlocked = false
        private set
    internal var tab = 0
    internal var historyFilter = 0
    internal var historyAll = true
    internal var historyQuery = ""
    internal var month: YearMonth = YearMonth.now()
    private lateinit var screen: FinanceCompose
    private var pendingExport: String? = null
    private var pendingImport: Uri? = null

    private val unlockDevice = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == RESULT_OK) {
            unlocked = true
            screen.refresh()
            consumeImport()
        }
    }

    private val importDocument = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        pendingImport = uri
        consumeImport()
    }

    private fun consumeImport() {
        if (!hasData || !unlocked) return
        val uri = pendingImport ?: return
        pendingImport = null
        try {
            val content = contentResolver.openInputStream(uri)?.use { FinanceFiles.read(it) }
                ?: throw IOException("No input stream")
            if (content.trimStart().startsWith("{")) forms.restoreBackup(content) else forms.importCsv(content)
        } catch (_: Exception) {
            toast("Не удалось прочитать файл")
        }
    }

    private val exportDocument = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val content = pendingExport
        pendingExport = null
        val uri = result.data?.data
        if (result.resultCode == RESULT_OK && uri != null && content != null) {
            try {
                contentResolver.openOutputStream(uri)?.use { it.write(content.toByteArray(Charsets.UTF_8)) }
                    ?: throw IOException("No output stream")
                toast("Файл сохранён")
            } catch (_: IOException) {
                toast("Не удалось сохранить файл")
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        savedInstanceState?.let {
            tab = it.getInt("tab")
            historyFilter = it.getInt("historyFilter")
            historyAll = it.getBoolean("historyAll", true)
            historyQuery = it.getString("historyQuery", "")
            month = YearMonth.parse(it.getString("month", month.toString()))
        }
        screen = FinanceCompose(this)
        screen.mount()
        openData()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt("tab", tab)
        outState.putInt("historyFilter", historyFilter)
        outState.putBoolean("historyAll", historyAll)
        outState.putString("historyQuery", historyQuery)
        outState.putString("month", month.toString())
        super.onSaveInstanceState(outState)
    }

    internal fun openData() {
        loadFailed = false
        screen.refresh()
        dataLoader.execute {
            try {
                val loaded = FinanceData(applicationContext)
                loaded.processRecurring(LocalDate.now())
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    data = loaded
                    forms = FinanceForms(this)
                    unlocked = unlocked || (data.pin().isEmpty() && !data.usesDeviceLock())
                    screen.refresh()
                    consumeImport()
                }
            } catch (_: Exception) {
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    loadFailed = true
                    screen.refresh()
                }
            }
        }
    }

    internal fun lock() {
        unlocked = false
        screen.refresh()
    }

    internal fun unlock(pin: String): Boolean {
        if (data.pin() != pin) return false
        unlocked = true
        screen.refresh()
        consumeImport()
        return true
    }

    @Suppress("DEPRECATION")
    internal fun confirmDeviceUnlock() {
        val intent = getSystemService(KeyguardManager::class.java).createConfirmDeviceCredentialIntent(
            "Деньги под Контролем", "Подтвердите доступ к данным приложения",
        )
        if (intent == null) toast("Настройте блокировку устройства, чтобы открыть приложение")
        else unlockDevice.launch(intent)
    }

    internal fun sortedTransactions() = FinanceData.objects(data.transactions()).sortedByDescending { it.optString("date") }

    internal fun openImport() = importDocument.launch(arrayOf("*/*"))

    internal fun exportCsv() = export("text/csv", "finance-operations.csv", FinanceFiles.csv(data))

    internal fun exportBackup() {
        try {
            export("application/json", "finance-backup.json", data.backup().toString(2))
        } catch (_: Exception) {
            toast("Не удалось создать копию")
        }
    }

    private fun export(mimeType: String, name: String, content: String) {
        pendingExport = content
        exportDocument.launch(
            Intent(Intent.ACTION_CREATE_DOCUMENT).setType(mimeType)
                .addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_TITLE, name),
        )
    }

    internal fun change(change: () -> Unit): Boolean {
        return try {
            change()
            screen.refreshData()
            true
        } catch (_: Exception) {
            toast("Не удалось сохранить изменения. Проверьте введённые данные.")
            false
        }
    }

    internal fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_LONG).show()

    internal fun amount(value: Double): String = format(value, data.currency())

    internal companion object {
        private val dataLoader = java.util.concurrent.Executors.newSingleThreadExecutor()

        fun format(value: Double, code: String): String {
            val number = NumberFormat.getNumberInstance(Locale.forLanguageTag("ru-RU"))
            number.maximumFractionDigits = 2
            return "${number.format(value)} ${FinanceData.symbol(code)}"
        }
    }
}
