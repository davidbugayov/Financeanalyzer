package com.davidbugayov.financeanalyzer

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

internal class FinanceForms(private val activity: FinanceActivity) {
    private val data get() = activity.data
    private var dialog by mutableStateOf<(@Composable () -> Unit)?>(null)

    @Composable
    fun Content() {
        dialog?.let { content -> key(content) { content() } }
    }

    private fun close() { dialog = null }

    fun transaction(previous: JSONObject?) {
        val wallets = FinanceData.objects(data.wallets())
        if (wallets.isEmpty()) {
            activity.toast("Сначала добавьте кошелёк")
            return
        }
        val old = previous ?: JSONObject()
        val walletNames = wallets.map { it.optString("name") }
        val walletIds = wallets.map { it.optString("id") }
        val initialType = FinanceData.valueIndex(FinanceData.TYPES, old.optString("type"), 0)
        val initialAmount = old.optDouble("originalAmount", old.optDouble("amount"))
        dialog = {
            var type by remember { mutableIntStateOf(initialType) }
            var source by remember { mutableIntStateOf(walletIds.indexOf(old.optString("walletId")).coerceAtLeast(0)) }
            var destination by remember { mutableIntStateOf(walletIds.indexOf(old.optString("targetWalletId")).coerceAtLeast(0)) }
            val categories = categoriesFor(FinanceData.TYPES[type])
            var category by remember(type) { mutableIntStateOf(categories.indexOf(old.optString("category")).coerceAtLeast(0)) }
            var subcategory by remember { mutableStateOf(old.optString("subcategory")) }
            var title by remember { mutableStateOf(old.optString("title")) }
            var note by remember { mutableStateOf(old.optString("note")) }
            var amount by remember { mutableStateOf(if (initialAmount.isNaN()) "" else kotlin.math.abs(initialAmount).toString()) }
            var currency by remember {
                mutableIntStateOf(FinanceData.valueIndex(FinanceData.CURRENCIES, old.optString("originalCurrency", data.currency()), 0))
            }
            var date by remember { mutableStateOf(old.optString("date", LocalDate.now().toString())) }
            var recurrence by remember { mutableIntStateOf(FinanceData.valueIndex(FinanceData.INTERVALS, old.optString("interval"), 0)) }
            var end by remember { mutableStateOf(old.optString("endDate")) }
            val transfer = type == 2

            Editor(if (previous == null) "Новая операция" else "Операция", save = {
                save {
                    val sourceId = walletIds[source]
                    val targetId = if (transfer) walletIds[destination] else ""
                    require(!transfer || sourceId != targetId)
                    val value = amount.number()
                    require(value > 0)
                    val code = FinanceData.CURRENCIES[currency]
                    val day = LocalDate.parse(date)
                    val interval = FinanceData.INTERVALS[recurrence]
                    val item = JSONObject(old.toString())
                        .put("id", old.optString("id", FinanceData.id()))
                        .put("amount", FinanceData.convert(value, code, data.currency()))
                        .put("originalAmount", value).put("originalCurrency", code)
                        .put("type", FinanceData.TYPES[type]).put("walletId", sourceId).put("targetWalletId", targetId)
                        .put("category", if (transfer) "Перевод" else categories[category])
                        .put("title", title.trim()).put("note", note.trim())
                        .put("subcategory", if (transfer) "" else subcategory.trim()).put("date", day.toString())
                    if (sourceId != old.optString("walletId")) item.remove("historicalWithoutBalance")
                    if (interval.isEmpty()) {
                        item.remove("interval")
                        item.remove("nextDate")
                    } else {
                        val sameSchedule = interval == old.optString("interval") && date == old.optString("date") && old.has("nextDate")
                        val next = if (sameSchedule) old.optString("nextDate") else FinanceData.nextDate(day, interval).toString()
                        item.put("interval", interval).put("nextDate", next)
                    }
                    if (interval.isEmpty() || end.isBlank()) item.remove("endDate") else {
                        val endDate = LocalDate.parse(end)
                        require(!endDate.isBefore(day))
                        item.put("endDate", endDate.toString())
                    }
                    data.putTransaction(item)
                    data.processRecurring(LocalDate.now())
                }
            }) {
                Choice("Тип", FinanceData.TYPE_LABELS.asList(), type) { type = it }
                Choice("Кошелёк", walletNames, source) { source = it }
                if (transfer) {
                    Choice("Кошелёк назначения", walletNames, destination) { destination = it }
                } else {
                    Choice("Категория", categories, category) { category = it }
                    Field("Подкатегория", subcategory, { subcategory = it })
                }
                Field("Название", title, { title = it })
                Field("Заметка", note, { note = it })
                Field("Сумма", amount, { amount = it }, KeyboardType.Decimal)
                Choice("Валюта", FinanceData.CURRENCIES.asList(), currency) { currency = it }
                PickDate("Дата", date, { date = it })
                Choice("Повтор", FinanceData.INTERVAL_LABELS.asList(), recurrence) { recurrence = it }
                if (recurrence != 0) PickDate("Дата окончания повтора", end, { end = it }, optional = true)
                if (previous != null) {
                    TextButton(onClick = {
                        dialog = {
                            AlertDialog(
                                onDismissRequest = ::close,
                                title = { Text("Удалить операцию?") },
                                confirmButton = {
                                    TextButton(onClick = { save { data.deleteTransaction(old.optString("id")) } }) {
                                        Text("Удалить", color = MaterialTheme.colorScheme.error)
                                    }
                                },
                                dismissButton = { TextButton(onClick = ::close) { Text("Отмена") } },
                            )
                        }
                    }) { Text("Удалить", color = MaterialTheme.colorScheme.error) }
                }
            }
        }
    }

    fun wallet(previous: JSONObject?) {
        val old = previous ?: JSONObject()
        dialog = {
            var name by remember { mutableStateOf(old.optString("name")) }
            var type by remember { mutableIntStateOf(FinanceData.valueIndex(FinanceData.WALLET_KEYS, old.optString("type"), 1)) }
            var balance by remember { mutableStateOf(old.optString("balance", "0")) }
            var limit by remember { mutableStateOf(old.optString("limit")) }
            var goal by remember { mutableStateOf(old.optString("goalAmount")) }
            var date by remember { mutableStateOf(old.optString("goalDate")) }
            Editor(if (previous == null) "Новый кошелёк" else "Кошелёк", save = {
                save {
                    require(name.isNotBlank())
                    val item = JSONObject(old.toString()).put("id", old.optString("id", FinanceData.id()))
                        .put("name", name.trim()).put("type", FinanceData.WALLET_KEYS[type])
                        .put("balance", balance.number()).put("limit", limit.optionalNumber())
                    if (goal.isBlank()) item.remove("goalAmount") else item.put("goalAmount", goal.number())
                    if (date.isBlank()) item.remove("goalDate") else item.put("goalDate", LocalDate.parse(date).toString())
                    data.saveWallet(item)
                }
            }) {
                Field("Название", name, { name = it })
                Choice("Тип кошелька", FinanceData.WALLET_TYPES.asList(), type) { type = it }
                Field("Баланс", balance, { balance = it }, KeyboardType.Text)
                Field("Лимит расходов", limit, { limit = it }, KeyboardType.Decimal)
                Field("Сумма цели", goal, { goal = it }, KeyboardType.Decimal)
                PickDate("Срок цели", date, { date = it }, optional = true)
            }
        }
    }

    fun budget() {
        val categories = categoriesFor("expense")
        dialog = {
            var selection by remember { mutableIntStateOf(0) }
            val category = categories[selection]
            var limit by remember(category) { mutableStateOf(data.budgets().optString(category)) }
            Editor("Бюджет категории", save = {
                save {
                    val cap = limit.optionalNumber()
                    data.update {
                        val budgets = it.getJSONObject("budgets")
                        if (cap > 0) budgets.put(category, cap) else budgets.remove(category)
                    }
                }
            }) {
                Choice("Категория расходов", categories, selection) { selection = it }
                Field("Месячный лимит", limit, { limit = it }, KeyboardType.Decimal)
            }
        }
    }

    fun categories() {
        dialog = {
            var type by remember { mutableIntStateOf(0) }
            var name by remember { mutableStateOf("") }
            Editor("Категории", save = {
                save {
                    val label = name.trim()
                    val key = FinanceData.TYPES[type]
                    require(label.isNotEmpty() && categoriesFor(key).none { it.equals(label, ignoreCase = true) })
                    data.update { it.getJSONArray("categories").put(
                        JSONObject().put("name", label).put("type", key).put("subcategories", JSONArray()),
                    ) }
                }
            }) {
                Choice("Тип", listOf("Расход", "Доход"), type) { type = it }
                Field("Название категории", name, { name = it })
                Text("Существующие категории", style = MaterialTheme.typography.titleSmall)
                FinanceData.objects(data.categories()).forEach { Text(it.optString("name")) }
            }
        }
    }

    fun schedules() {
        dialog = {
            val scheduled = activity.sortedTransactions().filter { it.optString("interval").isNotEmpty() }
            Editor("Регулярные операции", save = { transaction(null) }, action = "Добавить") {
                if (scheduled.isEmpty()) Text("Задайте периодичность при добавлении операции.")
                scheduled.forEach { item ->
                    val interval = FinanceData.valueIndex(FinanceData.INTERVALS, item.optString("interval"), 0)
                    TextButton(onClick = { transaction(item) }) {
                        Text("${item.optString("category")} · ${FinanceData.INTERVAL_LABELS[interval]} · ${item.optString("nextDate")}")
                    }
                }
            }
        }
    }

    fun currency() {
        dialog = {
            Editor("Валюта учёта") {
                FinanceData.CURRENCIES.forEach { code ->
                    TextButton(onClick = {
                        if (code == data.currency()) close() else save { data.setCurrency(code) }
                    }) { Text(if (code == data.currency()) "$code ✓" else code) }
                }
            }
        }
    }

    fun convert() {
        dialog = {
            var amount by remember { mutableStateOf("100") }
            var from by remember { mutableIntStateOf(1) }
            var to by remember { mutableIntStateOf(0) }
            var result by remember { mutableStateOf("") }
            Editor("Конвертер валют") {
                Field("Сумма", amount, { amount = it }, KeyboardType.Decimal)
                Choice("Из валюты", FinanceData.CURRENCIES.asList(), from) { from = it }
                Choice("В валюту", FinanceData.CURRENCIES.asList(), to) { to = it }
                Button(onClick = {
                    result = try {
                        val code = FinanceData.CURRENCIES[to]
                        FinanceActivity.format(FinanceData.convert(amount.number(), FinanceData.CURRENCIES[from], code), code)
                    } catch (_: IllegalArgumentException) {
                        "Введите сумму"
                    }
                }) { Text("Пересчитать") }
                if (result.isNotEmpty()) Text(result)
                Text("Справочный курс для расчёта без интернета", style = MaterialTheme.typography.bodySmall)
            }
        }
    }

    fun pin() = pinEditor(remove = false)
    fun removePin() = pinEditor(remove = true)

    private fun pinEditor(remove: Boolean) {
        dialog = {
            var old by remember { mutableStateOf("") }
            var next by remember { mutableStateOf("") }
            var confirmation by remember { mutableStateOf("") }
            Editor(if (remove) "Отключить PIN-код" else "Защита приложения", save = {
                save {
                    require(data.pin() == old)
                    if (remove) data.update { it.put("pin", "") } else {
                        require(next.matches(Regex("[0-9]{4}")) && next == confirmation)
                        data.update { it.put("pin", next).put("deviceLock", false) }
                    }
                }
            }) {
                if (data.pin().isNotEmpty()) PinField("Текущий PIN-код", old) { old = it }
                if (!remove) {
                    PinField("Новый PIN-код", next) { next = it }
                    PinField("Повторите PIN-код", confirmation) { confirmation = it }
                }
            }
        }
    }

    fun importCsv(content: String) {
        val entries = try {
            FinanceFiles.parseCsv(content, data.currency())
        } catch (_: Exception) {
            activity.toast("В CSV не найдены колонки даты и суммы или есть неверные значения")
            return
        }
        val wallets = FinanceData.objects(data.wallets())
        if (entries.isEmpty() || wallets.isEmpty()) {
            activity.toast(if (entries.isEmpty()) "В файле нет операций" else "Сначала добавьте кошелёк")
            return
        }
        dialog = {
            var index by remember { mutableIntStateOf(0) }
            Editor("Импорт CSV", save = { save { data.importTransactions(entries, wallets[index].optString("id")) } }) {
                Choice("Кошелёк для импорта", wallets.map { it.optString("name") }, index) { index = it }
                Text("Операций к импорту: ${entries.size}")
            }
        }
    }

    fun restoreBackup(content: String) {
        dialog = {
            Editor("Восстановить резервную копию?", save = { save { data.restore(JSONObject(content)) } }, action = "Восстановить") {
                Text("Операции, кошельки и бюджеты будут заменены данными из файла.")
            }
        }
    }

    private fun save(change: () -> Unit) {
        if (activity.change(change)) close()
    }

    private fun categoriesFor(type: String): List<String> = FinanceData.objects(data.categories())
        .filter { it.optString("type") == type }.map { it.optString("name") }.ifEmpty { listOf("Без категории") }

    @Composable
    private fun Editor(
        title: String,
        save: (() -> Unit)? = null,
        action: String = "Сохранить",
        content: @Composable ColumnScope.() -> Unit,
    ) {
        AlertDialog(
            onDismissRequest = ::close,
            title = { Text(title) },
            text = {
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
            },
            confirmButton = {
                if (save == null) TextButton(onClick = ::close) { Text("Закрыть") }
                else TextButton(onClick = save) { Text(action) }
            },
            dismissButton = {
                if (save != null) TextButton(onClick = ::close) { Text("Отмена") }
            },
        )
    }
}

@Composable
private fun Field(label: String, value: String, onChange: (String) -> Unit, keyboard: KeyboardType = KeyboardType.Text) {
    OutlinedTextField(
        value, onChange, Modifier.fillMaxWidth(), label = { Text(label) }, singleLine = true,
        shape = RoundedCornerShape(16.dp),
        keyboardOptions = KeyboardOptions(keyboardType = keyboard),
        visualTransformation = if (keyboard == KeyboardType.NumberPassword) PasswordVisualTransformation() else VisualTransformation.None,
    )
}

@Composable
private fun PinField(label: String, value: String, onChange: (String) -> Unit) {
    Field(label, value, { onChange(it.filter { char -> char in '0'..'9' }.take(4)) }, KeyboardType.NumberPassword)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Choice(label: String, items: List<String>, index: Int, onChoose: (Int) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = it }) {
        OutlinedTextField(
            value = items[index],
            onValueChange = {},
            modifier = Modifier.menuAnchor(MenuAnchorType.PrimaryNotEditable).fillMaxWidth(),
            label = { Text(label) },
            readOnly = true,
            singleLine = true,
            shape = RoundedCornerShape(16.dp),
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
        )
        ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            items.forEachIndexed { position, item ->
                DropdownMenuItem(text = { Text(item) }, onClick = {
                    expanded = false
                    onChoose(position)
                })
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PickDate(label: String, date: String, onChange: (String) -> Unit, optional: Boolean = false) {
    var showPicker by remember { mutableStateOf(false) }
    Column {
        Text(label, style = MaterialTheme.typography.labelMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { showPicker = true }, modifier = Modifier.weight(1f)) {
                Text(date.ifEmpty { "Выбрать дату" })
            }
            if (optional && date.isNotEmpty()) TextButton(onClick = { onChange("") }) { Text("Сбросить") }
        }
    }
    if (showPicker) {
        val initial = runCatching { LocalDate.parse(date) }.getOrDefault(LocalDate.now())
        val picker = rememberDatePickerState(initialSelectedDateMillis = initial.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli())
        DatePickerDialog(
            onDismissRequest = { showPicker = false },
            confirmButton = {
                TextButton(onClick = {
                    picker.selectedDateMillis?.let {
                        onChange(Instant.ofEpochMilli(it).atOffset(ZoneOffset.UTC).toLocalDate().toString())
                    }
                    showPicker = false
                }) { Text("Выбрать") }
            },
            dismissButton = { TextButton(onClick = { showPicker = false }) { Text("Отмена") } },
        ) { DatePicker(state = picker) }
    }
}

private fun String.number(): Double = trim().replace(',', '.').toDouble().also { require(it.isFinite()) }
private fun String.optionalNumber(): Double = if (isBlank()) 0.0 else number()
