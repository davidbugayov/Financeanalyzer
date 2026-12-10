package com.davidbugayov.financeanalyzer

import android.content.Context
import android.content.SharedPreferences
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import kotlin.math.abs

internal object LegacySnapshot {
    private val pinPattern = Regex("[0-9]{4}")

    fun read(context: Context): JSONObject {
        val databaseFile = context.getDatabasePath("finance_analyzer.db")
        val settings = context.preferences("finance_analyzer_prefs")
        val wallets = context.preferences("wallet_prefs")
        val categories = context.preferences("category_preferences")
        val sources = context.preferences("source_preferences")
        val hasLegacyData = databaseFile.exists() || listOf(settings, wallets, categories, sources).any { it.all.isNotEmpty() }
        val lockEnabled = settings.getBoolean("app_lock_enabled", false)
        val snapshot = JSONObject()
            .put("hasLegacyData", hasLegacyData)
            .put("wallets", wallets.array("wallets"))
            .put("incomeCategories", categories.array("income_categories"))
            .put("expenseCategories", categories.array("expense_categories"))
            .put("deletedIncomeCategories", categories.array("deleted_default_income_categories"))
            .put("deletedExpenseCategories", categories.array("deleted_default_expense_categories"))
            .put("sources", sources.array("custom_sources"))
            .put("deletedSources", sources.array("deleted_default_sources"))
            .put("currency", settings.getString("currency", null))
            .put("language", settings.getString("app_language", null))
            .put("deviceLock", settings.getBoolean("biometric_enabled", false) && !lockEnabled)
        if (lockEnabled) {
            val pin = settings.getString("pin_code", null)
            check(pin != null && pinPattern.matches(pin)) { "Legacy app lock needs a supported PIN" }
            snapshot.put("pin", pin)
        }

        val achievements = context.preferences("achievements")
        val progress = JSONArray()
        for (key in achievements.all.keys) {
            if (!key.endsWith("_progress")) continue
            val id = key.removeSuffix("_progress")
            val date = achievements.getLong("${id}_date", 0)
            progress.put(JSONObject().put("id", id).put("progress", achievements.getInt(key, 0))
                .put("unlocked", achievements.getBoolean("${id}_unlocked", false))
                .put("date", if (date > 0) localDate(date) else null))
        }
        val transactions = JSONArray()
        val subcategories = JSONArray()
        if (databaseFile.exists()) {
            SQLiteDatabase.openDatabase(databaseFile.path, null, SQLiteDatabase.OPEN_READONLY).use { database ->
                check(database.version == 20) { "Unsupported legacy database schema" }
                database.rawQuery("SELECT * FROM subcategories", null).use { rows ->
                    while (rows.moveToNext()) {
                        subcategories.put(JSONObject().put("id", rows.long("id"))
                            .put("name", rows.string("name")).put("categoryId", rows.string("category_id")))
                    }
                }
                database.rawQuery("SELECT * FROM transactions ORDER BY date DESC, id DESC", null).use { rows ->
                    while (rows.moveToNext()) {
                        val timestamp = rows.long("date")
                        val subcategoryColumn = rows.getColumnIndexOrThrow("subcategory_id")
                        transactions.put(JSONObject()
                            .put("id", rows.string("id_string")).put("amount", rows.string("amount"))
                            .put("category", rows.string("category")).put("categoryId", rows.string("categoryId"))
                            .put("isExpense", rows.int("isExpense") != 0).put("isTransfer", rows.int("isTransfer") != 0)
                            .put("timestamp", timestamp).put("date", localDate(timestamp))
                            .put("note", rows.string("note")).put("title", rows.string("title"))
                            .put("source", rows.string("source")).put("sourceColor", rows.int("sourceColor"))
                            .put("walletIds", rows.string("wallet_ids"))
                            .put("subcategoryId", if (rows.isNull(subcategoryColumn)) JSONObject.NULL else rows.getLong(subcategoryColumn)))
                    }
                }
            }
        }
        return snapshot.put("achievements", progress).put("transactions", transactions).put("subcategories", subcategories)
    }

    fun migrate(snapshot: JSONObject): JSONObject {
        val currency = snapshot.optString("currency", "RUB")
        val wallets = JSONArray()
        val transactions = JSONArray()
        val categories = JSONArray()
        addCategories(categories, snapshot, expense = true)
        addCategories(categories, snapshot, expense = false)
        for (entry in FinanceData.objects(snapshot.getJSONArray("wallets"))) {
            val wallet = JSONObject()
                .put("id", entry.getString("id")).put("name", entry.getString("name"))
                .put("type", entry.optString("type", "other").lowercase()).put("color", entry.optInt("color", 0))
                .put("balance", money(entry.optJSONObject("balance"), currency))
                .put("limit", money(entry.optJSONObject("limit"), currency))
                .put("spent", money(entry.optJSONObject("spent"), currency))
                .put("parentWalletId", entry.opt("parentWalletId")).put("legacyBudget", entry)
            if (entry.has("goalAmount")) wallet.put("goalAmount", money(entry.optJSONObject("goalAmount"), currency))
            if (entry.optLong("goalDate") > 0) wallet.put("goalDate", localDate(entry.getLong("goalDate")))
            wallets.put(wallet)
        }
        val deletedSources = snapshot.getJSONArray("deletedSources")
        for (source in FinanceData.objects(snapshot.getJSONArray("sources"))) {
            val name = source.getString("name")
            if (!deletedSources.contains(name)) sourceWallet(wallets, name, "")
        }

        val children = FinanceData.objects(snapshot.getJSONArray("subcategories"))
        for (entry in FinanceData.objects(snapshot.getJSONArray("transactions"))) {
            val parts = entry.getString("amount").split(',')
            val original = parts.first().toDouble()
            val originalCurrency = parts.getOrElse(1) { "RUB" }
            val transfer = entry.getBoolean("isTransfer")
            val expense = entry.getBoolean("isExpense")
            val type = when {
                transfer -> "transfer"
                expense -> "expense"
                else -> "income"
            }
            val categoryName = entry.optString("category", "").ifEmpty { "Без категории" }
            val category = if (transfer) null else category(categories, categoryName, expense)
            val ids = entry.optString("walletIds").split(',').filter(String::isNotEmpty).distinct()
            val existingWalletId = ids.firstOrNull { FinanceData.find(wallets, it) != null }
            val walletId = existingWalletId ?: sourceWallet(wallets, entry.optString("source", "Без источника"), ids.firstOrNull().orEmpty())
            val target = if (transfer) ids.firstOrNull { it != walletId && FinanceData.find(wallets, it) != null }.orEmpty() else ""
            val subcategory = children.lastOrNull { entry.optLong("subcategoryId", -1) == it.optLong("id") }?.getString("name").orEmpty()
            if (category != null && subcategory.isNotEmpty()) {
                val subcategories = category.getJSONArray("subcategories")
                if (!subcategories.contains(subcategory)) subcategories.put(subcategory)
            }
            transactions.put(JSONObject()
                .put("id", entry.getString("id")).put("date", entry.getString("date")).put("type", type)
                .put("amount", FinanceData.convert(abs(original), originalCurrency, currency))
                .put("originalAmount", original).put("originalCurrency", originalCurrency)
                .put("category", categoryName).put("subcategory", subcategory)
                .put("walletId", walletId).put("targetWalletId", target)
                .put("historicalWithoutBalance", existingWalletId == null)
                .put("title", entry.optString("title")).put("note", entry.optString("note")).put("legacy", entry))
        }
        if (wallets.length() == 0) wallets.put(basicWallet("cash", "Наличные", "cash"))
        return JSONObject().put("schema", 1).put("currency", currency)
            .put("pin", snapshot.optString("pin")).put("language", snapshot.optString("language", "ru"))
            .put("deviceLock", snapshot.optBoolean("deviceLock")).put("legacyMigrated", snapshot.optBoolean("hasLegacyData"))
            .put("categories", categories).put("wallets", wallets).put("transactions", transactions)
            .put("legacyAchievements", snapshot.getJSONArray("achievements")).put("budgets", JSONObject())
    }

    private fun addCategories(categories: JSONArray, snapshot: JSONObject, expense: Boolean) {
        val defaults = if (expense) FinanceData.EXPENSE_CATEGORIES else FinanceData.INCOME_CATEGORIES
        val deleted = snapshot.getJSONArray(if (expense) "deletedExpenseCategories" else "deletedIncomeCategories")
        for (name in defaults) {
            if (!deleted.contains(name)) category(categories, name, expense)
        }
        val custom = snapshot.getJSONArray(if (expense) "expenseCategories" else "incomeCategories")
        for (item in FinanceData.objects(custom)) {
            category(categories, item.getString("name"), expense).put("legacy", item)
        }
    }

    private fun category(categories: JSONArray, name: String, expense: Boolean): JSONObject {
        val type = if (expense) "expense" else "income"
        return FinanceData.objects(categories).firstOrNull {
            it.optString("type") == type && it.optString("name") == name
        } ?: JSONObject().put("name", name).put("type", type).put("subcategories", JSONArray())
            .also { categories.put(it) }
    }

    private fun JSONArray.contains(name: String): Boolean = (0 until length()).any { optString(it) == name }

    private fun sourceWallet(wallets: JSONArray, name: String, id: String): String {
        val existing = FinanceData.objects(wallets).firstOrNull {
            if (id.isEmpty()) it.optString("name") == name else it.optString("id") == id
        }
        if (existing != null) return existing.getString("id")
        val newId = id.ifEmpty { "legacy-source:$name" }
        wallets.put(basicWallet(newId, name.ifEmpty { "Без источника" }, "other"))
        return newId
    }

    private fun basicWallet(id: String, name: String, type: String): JSONObject =
        JSONObject().put("id", id).put("name", name).put("type", type).put("balance", 0).put("limit", 0)

    private fun money(value: JSONObject?, currency: String): Double = if (value == null) 0.0 else
        FinanceData.convert(value.getDouble("amount"), value.optString("currency", currency), currency)

    private fun localDate(timestamp: Long): String =
        Instant.ofEpochMilli(timestamp).atZone(ZoneId.systemDefault()).toLocalDate().toString()

    private fun Context.preferences(name: String): SharedPreferences = getSharedPreferences(name, Context.MODE_PRIVATE)
    private fun SharedPreferences.array(key: String): JSONArray = JSONArray(getString(key, "[]"))
    private fun Cursor.string(name: String): String? = getString(getColumnIndexOrThrow(name))
    private fun Cursor.int(name: String): Int = getInt(getColumnIndexOrThrow(name))
    private fun Cursor.long(name: String): Long = getLong(getColumnIndexOrThrow(name))
}
