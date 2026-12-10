package com.davidbugayov.financeanalyzer

import android.content.Context
import android.util.AtomicFile
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.time.LocalDate
import java.time.YearMonth
import java.util.UUID
import kotlin.math.pow

internal class FinanceData(context: Context) {
    private val file = AtomicFile(File(context.filesDir, "finance-v61.json"))
    private var payload: JSONObject

    init {
        val existing = file.baseFile.exists() || File(file.baseFile.path + ".bak").exists()
        payload = if (existing) JSONObject(file.readFully().toString(Charsets.UTF_8))
            else LegacySnapshot.migrate(LegacySnapshot.read(context))
        validate(payload)
        if (!existing) persist(payload)
    }

    fun transactions(): JSONArray = payload.getJSONArray("transactions")
    fun wallets(): JSONArray = payload.getJSONArray("wallets")
    fun categories(): JSONArray = payload.getJSONArray("categories")
    fun budgets(): JSONObject = payload.getJSONObject("budgets")
    fun currency(): String = payload.optString("currency", "RUB")
    fun pin(): String = payload.optString("pin", "")
    fun usesDeviceLock(): Boolean = payload.optBoolean("deviceLock")
    fun balanceHidden(): Boolean = payload.optBoolean("balanceHidden")

    fun backup(): JSONObject = JSONObject(payload.toString()).apply {
        remove("pin")
        remove("deviceLock")
    }

    fun restore(backup: JSONObject) {
        validate(backup)
        for (entry in objects(backup.getJSONArray("transactions"))) {
            if (!entry.getDouble("amount").isFinite()) throw JSONException("Invalid transaction amount")
            val interval = entry.optString("interval")
            if (interval.isEmpty()) continue
            if (interval !in INTERVALS) throw JSONException("Invalid recurrence interval")
            LocalDate.parse(entry.getString("nextDate"))
            if (entry.has("endDate")) LocalDate.parse(entry.getString("endDate"))
        }
        for (wallet in objects(backup.getJSONArray("wallets"))) {
            if (!wallet.getDouble("balance").isFinite()) throw JSONException("Invalid wallet balance")
        }
        val next = JSONObject(backup.toString()).put("pin", pin()).put("deviceLock", usesDeviceLock())
        persist(next)
        payload = next
    }

    fun update(change: (JSONObject) -> Unit) {
        val next = JSONObject(payload.toString())
        change(next)
        persist(next)
        payload = next
    }

    private fun persist(data: JSONObject) {
        val output = file.startWrite()
        try {
            output.write(data.toString().toByteArray(Charsets.UTF_8))
            file.finishWrite(output)
        } catch (failure: IOException) {
            file.failWrite(output)
            throw failure
        }
    }

    private fun validate(data: JSONObject) {
        if (data.getInt("schema") != 1) throw JSONException("Unsupported backup format")
        for (entry in objects(data.getJSONArray("transactions"))) {
            entry.getString("id")
            entry.getDouble("amount")
            LocalDate.parse(entry.getString("date"))
            if (entry.getString("type") !in TYPES) throw JSONException("Invalid transaction type")
        }
        for (wallet in objects(data.getJSONArray("wallets"))) {
            wallet.getString("id")
            wallet.getString("name")
            wallet.getDouble("balance")
        }
        for (category in objects(data.getJSONArray("categories"))) category.getString("name")
        data.getJSONObject("budgets")
    }

    fun putTransaction(transaction: JSONObject) {
        update { data ->
            val entries = data.getJSONArray("transactions")
            val wallets = data.getJSONArray("wallets")
            val existing = indexOf(entries, transaction.getString("id"))
            if (existing >= 0) adjustBalances(wallets, entries.getJSONObject(existing), -1)
            adjustBalances(wallets, transaction, 1)
            if (existing < 0) entries.put(transaction) else entries.put(existing, transaction)
        }
    }

    fun deleteTransaction(id: String) {
        update { data ->
            val entries = data.getJSONArray("transactions")
            val index = indexOf(entries, id)
            if (index >= 0) {
                adjustBalances(data.getJSONArray("wallets"), entries.getJSONObject(index), -1)
                entries.remove(index)
            }
        }
    }

    private fun adjustBalances(wallets: JSONArray, transaction: JSONObject, direction: Int) {
        if (transaction.optBoolean("historicalWithoutBalance")) return
        val amount = transaction.getDouble("amount") * direction
        val sourceDelta = if (transaction.getString("type") == "income") amount else -amount
        alterBalance(wallets, transaction.optString("walletId"), sourceDelta)
        alterBalance(wallets, transaction.optString("targetWalletId"), amount)
    }

    private fun alterBalance(wallets: JSONArray, id: String, delta: Double) {
        val wallet = find(wallets, id) ?: return
        wallet.put("balance", wallet.optDouble("balance", 0.0) + delta)
    }

    fun saveWallet(wallet: JSONObject) {
        update { data ->
            val list = data.getJSONArray("wallets")
            val index = indexOf(list, wallet.getString("id"))
            if (index < 0) list.put(wallet) else list.put(index, wallet)
        }
    }

    fun importTransactions(operations: List<JSONObject>, walletId: String) {
        update { data ->
            val entries = data.getJSONArray("transactions")
            val wallets = data.getJSONArray("wallets")
            for (operation in operations) {
                val fields = operation.keys().asSequence().toList().toTypedArray()
                val item = JSONObject(operation, fields).put("walletId", walletId)
                val target = item.optString("targetName")
                item.remove("targetName")
                if (item.optString("type") == "transfer") {
                    objects(wallets).firstOrNull {
                        it.optString("name") == target && it.optString("id") != walletId
                    }?.let { item.put("targetWalletId", it.optString("id")) }
                    if (!item.has("targetWalletId")) item.put("historicalWithoutBalance", true)
                }
                adjustBalances(wallets, item, 1)
                entries.put(item)
            }
        }
    }

    fun setCurrency(code: String) {
        update { data ->
            val previous = data.getString("currency")
            for (entry in objects(data.getJSONArray("transactions"))) {
                val original = entry.optDouble("originalAmount", entry.optDouble("amount", 0.0))
                val originalCode = entry.optString("originalCurrency", previous)
                entry.put("amount", convert(original, originalCode, code))
                    .put("originalAmount", original).put("originalCurrency", originalCode)
            }
            for (wallet in objects(data.getJSONArray("wallets"))) {
                for (key in listOf("balance", "limit", "spent", "goalAmount")) {
                    if (wallet.has(key)) wallet.put(key, convert(wallet.optDouble(key, 0.0), previous, code))
                }
            }
            val budgets = data.getJSONObject("budgets")
            for (key in budgets.keys()) budgets.put(key, convert(budgets.getDouble(key), previous, code))
            data.put("currency", code)
        }
    }

    fun processRecurring(today: LocalDate) {
        if (objects(transactions()).none { due(it, today) }) return
        update { data ->
            val entries = data.getJSONArray("transactions")
            val wallets = data.getJSONArray("wallets")
            for (template in objects(entries)) {
                if (!due(template, today)) continue
                val interval = template.optString("interval")
                var next = LocalDate.parse(template.getString("nextDate"))
                val last = if (template.has("endDate")) LocalDate.parse(template.getString("endDate")) else today
                while (next <= today && next <= last) {
                    val id = "${template.getString("id")}@$next"
                    if (indexOf(entries, id) < 0) {
                        val item = JSONObject(template.toString()).put("id", id).put("date", next.toString())
                        item.remove("interval")
                        item.remove("nextDate")
                        item.remove("endDate")
                        item.remove("historicalWithoutBalance")
                        entries.put(item)
                        adjustBalances(wallets, item, 1)
                    }
                    next = nextDate(next, interval)
                }
                template.put("nextDate", next.toString())
            }
        }
    }

    private fun due(entry: JSONObject, today: LocalDate): Boolean {
        val next = entry.optString("nextDate")
        val end = entry.optString("endDate")
        return entry.optString("interval").isNotEmpty() && next.isNotEmpty() && next <= today.toString() &&
            (end.isEmpty() || next <= end)
    }

    fun total(type: String, month: YearMonth?): Double = objects(transactions()).sumOf { item ->
        if (item.optString("type") == type && (month == null || item.inMonth(month))) item.optDouble("amount", 0.0)
        else 0.0
    }

    fun expenses(month: YearMonth): Map<String, Double> {
        val byCategory = linkedMapOf<String, Double>()
        for (item in objects(transactions())) {
            if (item.optString("type") != "expense" || !item.inMonth(month)) continue
            val category = item.optString("category", "Без категории")
            byCategory[category] = byCategory.getOrDefault(category, 0.0) + item.optDouble("amount", 0.0)
        }
        return byCategory
    }

    fun healthScore(month: YearMonth): Int {
        val entries = objects(transactions()).count { it.inMonth(month) && it.optString("type") != "transfer" }
        if (entries == 0) return -1
        val income = total("income", month)
        val expenses = total("expense", month)
        val wallets = objects(wallets())
        val limit = wallets.sumOf { it.optDouble("limit", 0.0) }
        val hasReserves = wallets.any {
            it.optString("type") in listOf("savings", "investment", "goal") && it.optDouble("balance", 0.0) > 0
        }
        val savingsRate = if (income > 0) ((income - expenses) / income).coerceAtLeast(0.0) else 0.0
        val savingsScore = (savingsRate * 175).coerceAtMost(35.0)
        val control = when {
            limit > 0 -> (25 - (expenses / limit - 1).coerceAtLeast(0.0) * 30).coerceAtLeast(5.0)
            expenses <= income -> 22.0
            else -> 10.0
        }
        val stability = when {
            income <= 0 -> 8
            entries >= 10 -> 20
            else -> 14
        }
        val reserveScore = if (hasReserves) 20 else 10
        return Math.round(savingsScore + control + stability + reserveScore).toInt()
    }

    fun projection(month: YearMonth): DoubleArray {
        val signals = (3L downTo 1L).map { total("expense", month.minusMonths(it)) }
            .filter { it > 0 }.toMutableList()
        val today = LocalDate.now()
        val current = total("expense", month)
        if (current > 0 && today.dayOfMonth >= 5) signals.add(current * month.lengthOfMonth() / today.dayOfMonth)
        val recent = signals.lastOrNull() ?: 0.0
        val previous = signals.getOrNull(signals.lastIndex - 1)
        var baseline = when {
            previous == null -> recent
            signals.size == 2 -> .6 * recent + .4 * previous
            else -> .5 * recent + .3 * previous + .2 * signals[signals.lastIndex - 2]
        }
        val trend = if (previous == null) 0.0 else (((recent - previous) / previous) * .5).coerceIn(-.08, .12)
        val budgets = budgets()
        val budgetTotal = budgets.keys().asSequence().sumOf { budgets.optDouble(it, 0.0) }
        if (baseline > 0 && budgetTotal > 0) baseline = baseline * .8 + budgetTotal * .2
        return DoubleArray(3) { index ->
            val target = month.plusMonths(index + 1L)
            val season = when (target.monthValue) {
                12 -> 1.12
                1 -> .95
                else -> 1 + .02 * index
            }
            maxOf(recurringExpenses(target), baseline * (1 + trend).pow(index + 1) * season)
        }
    }

    private fun recurringExpenses(month: YearMonth): Double {
        var total = 0.0
        val monthEnd = month.atEndOfMonth()
        for (item in objects(transactions())) {
            val interval = item.optString("interval")
            if (interval.isEmpty() || item.optString("type") != "expense") continue
            var date = LocalDate.parse(item.optString("nextDate"))
            val last = if (item.has("endDate")) minOf(LocalDate.parse(item.optString("endDate")), monthEnd) else monthEnd
            while (date <= last) {
                if (YearMonth.from(date) == month) total += item.optDouble("amount", 0.0)
                date = nextDate(date, interval)
            }
        }
        return total
    }

    private fun JSONObject.inMonth(month: YearMonth): Boolean = optString("date").startsWith(month.toString())

    companion object {
        val CURRENCIES = arrayOf("RUB", "USD", "EUR", "GBP", "JPY", "CNY", "KZT", "BYN", "UAH", "TRY")
        private val perUsd = doubleArrayOf(92.5, 1.0, .92, .79, 150.0, 7.24, 490.0, 3.27, 41.0, 35.0)
        private val symbols = arrayOf("₽", "$", "€", "£", "¥", "¥", "₸", "Br", "₴", "₺")
        val EXPENSE_CATEGORIES = arrayOf(
            "Продукты", "Транспорт", "Кафе и рестораны", "Жилье и ЖКХ", "Здоровье", "Одежда и обувь",
            "Развлечения", "Связь и Интернет", "Образование", "Путешествия", "Другие расходы",
        )
        val INCOME_CATEGORIES = arrayOf("Зарплата", "Подработка", "Инвестиции", "Подарки", "Другие доходы")
        val WALLET_TYPES = arrayOf("Наличные", "Карта", "Сбережения", "Инвестиции", "Цель", "Другое")
        val WALLET_KEYS = arrayOf("cash", "card", "savings", "investment", "goal", "other")
        val INTERVAL_LABELS = arrayOf("Без повтора", "Ежедневно", "Еженедельно", "Раз в 2 недели", "Ежемесячно", "Ежегодно")
        val INTERVALS = arrayOf("", "daily", "weekly", "biweekly", "monthly", "yearly")
        val TYPE_LABELS = arrayOf("Расход", "Доход", "Перевод")
        val TYPES = arrayOf("expense", "income", "transfer")

        fun nextDate(date: LocalDate, interval: String): LocalDate = when (interval) {
            "daily" -> date.plusDays(1)
            "weekly" -> date.plusWeeks(1)
            "biweekly" -> date.plusWeeks(2)
            "monthly" -> date.plusMonths(1)
            "yearly" -> date.plusYears(1)
            else -> throw IllegalArgumentException("Unknown frequency")
        }

        fun objects(array: JSONArray?): List<JSONObject> = if (array == null) emptyList() else
            (0 until array.length()).mapNotNull { array.optJSONObject(it) }

        private fun indexOf(list: JSONArray, id: String): Int {
            if (id.isEmpty()) return -1
            return (0 until list.length()).firstOrNull { list.optJSONObject(it)?.optString("id") == id } ?: -1
        }

        fun find(list: JSONArray, id: String): JSONObject? = list.optJSONObject(indexOf(list, id))
        fun valueIndex(values: Array<String>, value: String, fallback: Int): Int =
            values.indexOf(value).takeIf { it >= 0 } ?: fallback

        fun convert(amount: Double, from: String, to: String): Double = if (from == to) amount else
            amount * perUsd[valueIndex(CURRENCIES, to, 0)] / perUsd[valueIndex(CURRENCIES, from, 0)]

        fun symbol(currency: String): String = symbols[valueIndex(CURRENCIES, currency, 0)]
        fun id(): String = UUID.randomUUID().toString()
    }
}
