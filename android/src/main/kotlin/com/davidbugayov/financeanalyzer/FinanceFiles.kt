package com.davidbugayov.financeanalyzer

import org.json.JSONObject
import java.io.IOException
import java.io.InputStream
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import kotlin.math.abs

internal object FinanceFiles {
    private val lineBreak = Regex("\\R")
    private val isoDate = Regex("^\\d{4}-\\d{2}-\\d{2}.*")
    private val shortDate = DateTimeFormatter.ofPattern("d.M.uuuu")
    private val whitespace = Regex("[\\s\u00a0\u202f]")

    fun read(input: InputStream): String = input.readBytes().toString(Charsets.UTF_8).removePrefix("\uFEFF")

    fun csv(data: FinanceData): String = buildString {
        append("\uFEFFДата;Сумма;Валюта;Тип;Категория;Название;Заметка;Кошелёк;Получатель\r\n")
        for (item in FinanceData.objects(data.transactions())) {
            val cells = listOf(
                item.optString("date"), item.optString("originalAmount", item.optString("amount")),
                item.optString("originalCurrency", data.currency()), item.optString("type"), item.optString("category"),
                item.optString("title"), item.optString("note"), walletName(data, item.optString("walletId")),
                walletName(data, item.optString("targetWalletId")),
            )
            cells.joinTo(this, separator = ";", postfix = "\r\n") { value ->
                "\"${value.replace("\"", "\"\"")}\""
            }
        }
    }

    private fun walletName(data: FinanceData, id: String): String =
        FinanceData.find(data.wallets(), id)?.optString("name").orEmpty()

    fun parseCsv(text: String, base: String): List<JSONObject> {
        val first = text.split(lineBreak, limit = 2).first()
        val separator = when {
            ';' in first -> ';'
            '\t' in first -> '\t'
            else -> ','
        }
        val rows = parse(text, separator)
        val headings = rows.firstOrNull() ?: throw IOException("Empty CSV")
        val date = column(headings, "date", "дата", "дата операции", "дата платежа", "дата и время операции")
        val sum = column(headings, "amount", "сумма", "сумма операции", "сумма платежа", "сумма в валюте операции")
        if (date < 0 || sum < 0) throw IOException("Missing required columns")
        val type = column(headings, "type", "тип", "тип операции")
        val category = column(headings, "category", "категория")
        val note = column(headings, "note", "заметка", "описание", "назначение платежа")
        val title = column(headings, "title", "название")
        val currency = column(headings, "currency", "валюта", "валюта операции")
        val target = column(headings, "target", "получатель")
        return buildList {
            for (row in rows.drop(1)) {
                if (row.all(String::isEmpty)) continue
                val rawDate = cell(row, date)
                val day = if (isoDate.matches(rawDate)) LocalDate.parse(rawDate.take(10))
                    else LocalDate.parse(rawDate.substringBefore(' '), shortDate)
                val raw = cell(row, sum).replace(whitespace, "").replace(',', '.').toDouble()
                if (!raw.isFinite() || raw == 0.0) continue
                val direction = cell(row, type).lowercase()
                val operationType = when (direction) {
                    "transfer", "перевод" -> "transfer"
                    "expense", "расход", "списание" -> "expense"
                    "income", "доход", "пополнение" -> "income"
                    else -> if (raw < 0) "expense" else "income"
                }
                val code = cell(row, currency).uppercase().ifEmpty { base }
                if (code !in FinanceData.CURRENCIES) throw IOException("Unsupported currency")
                add(JSONObject().put("id", FinanceData.id()).put("date", day.toString())
                    .put("originalAmount", abs(raw)).put("originalCurrency", code)
                    .put("amount", FinanceData.convert(abs(raw), code, base)).put("type", operationType)
                    .put("category", cell(row, category).ifEmpty { "Без категории" })
                    .put("note", cell(row, note)).put("title", cell(row, title)).put("targetName", cell(row, target)))
            }
        }
    }

    private fun column(labels: List<String>, vararg names: String): Int =
        labels.indexOfFirst { it.trim().lowercase() in names }

    private fun cell(row: List<String>, index: Int): String = row.getOrNull(index)?.trim().orEmpty()

    private fun parse(text: String, delimiter: Char): List<List<String>> {
        val rows = mutableListOf<List<String>>()
        var row = mutableListOf<String>()
        val field = StringBuilder()
        var quoted = false
        var index = 0
        while (index < text.length) {
            val ch = text[index++]
            when {
                ch == '"' -> if (quoted && text.getOrNull(index) == '"') {
                    field.append('"')
                    index++
                } else {
                    quoted = !quoted
                }
                !quoted && (ch == delimiter || ch == '\n' || ch == '\r') -> {
                    row.add(field.toString())
                    field.clear()
                    if (ch != delimiter) {
                        if (ch == '\r' && text.getOrNull(index) == '\n') index++
                        rows.add(row)
                        row = mutableListOf()
                    }
                }
                else -> field.append(ch)
            }
        }
        if (quoted) throw IOException("Unclosed quote")
        if (field.isNotEmpty() || row.isNotEmpty()) {
            row.add(field.toString())
            rows.add(row)
        }
        return rows
    }
}
