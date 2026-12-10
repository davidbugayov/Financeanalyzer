package com.davidbugayov.financeanalyzer

import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import org.json.JSONObject
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

private val locale = Locale.forLanguageTag("ru-RU")
private val monthFormat = DateTimeFormatter.ofPattern("LLLL yyyy", locale)
private val shortMonth = DateTimeFormatter.ofPattern("MMM", locale)
private val dayFormat = DateTimeFormatter.ofPattern("d MMM yyyy", locale)
private val tabs = listOf("Главная", "История", "Аналитика", "Кошельки", "Профиль")
private val tabIcons = listOf(R.drawable.ic_home, R.drawable.ic_history, R.drawable.ic_chart, R.drawable.ic_wallet, R.drawable.ic_profile)
private val types = listOf("Все операции", "Расходы", "Доходы", "Переводы")

internal class FinanceCompose(private val activity: FinanceActivity) {
    private var revision by mutableIntStateOf(0)

    private var dataRevision by mutableIntStateOf(0)

    fun refresh() { revision++ }

    fun refreshData() { dataRevision++ }

    fun mount() {
        activity.enableEdgeToEdge()
        activity.setContent {
            MaterialTheme(colorScheme = lightColorScheme(
                primary = colorResource(R.color.finance_action),
                primaryContainer = colorResource(R.color.finance_selection),
                onPrimaryContainer = colorResource(R.color.finance_ink),
                surfaceTint = colorResource(R.color.finance_action),
                secondaryContainer = colorResource(R.color.finance_selection),
                onSecondaryContainer = colorResource(R.color.finance_action),
                background = colorResource(R.color.finance_background),
                onBackground = colorResource(R.color.finance_ink),
                surface = colorResource(R.color.finance_surface),
                surfaceContainer = colorResource(R.color.finance_surface),
                surfaceContainerHigh = colorResource(R.color.finance_background),
                surfaceContainerHighest = colorResource(R.color.finance_selection),
                onSurface = colorResource(R.color.finance_ink),
                onSurfaceVariant = colorResource(R.color.finance_muted),
                outline = colorResource(R.color.finance_muted),
                outlineVariant = colorResource(R.color.finance_outline),
                error = colorResource(R.color.finance_expense),
            )) {
                val state = remember(revision) {
                    ScreenState(activity.tab, activity.month, activity.historyAll, activity.historyFilter, activity.historyQuery)
                }
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    when {
                        activity.loadFailed -> Centered {
                            Heading("Не удалось загрузить данные")
                            Text("Старая база сохранена. Можно повторить загрузку.")
                            Button(onClick = activity::openData) { Text("Повторить") }
                        }
                        !activity.hasData -> Centered { Text("Загрузка данных…") }
                        !activity.unlocked -> LockContent(
                            activity.data.usesDeviceLock(), activity::confirmDeviceUnlock, activity::unlock,
                        )
                        else -> {
                            AppContent(state)
                            activity.forms.Content()
                        }
                    }
                }
            }
        }
    }

    private fun selectTab(index: Int) {
        activity.tab = index
        refresh()
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun AppContent(state: ScreenState) {
        BackHandler(state.tab != 0) { selectTab(0) }
        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            topBar = {
                TopAppBar(
                    title = {
                        Text(
                            if (state.tab == 0) "Деньги под Контролем" else tabs[state.tab],
                            modifier = Modifier.semantics { heading() },
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.SemiBold,
                        )
                    },
                    actions = {
                        Box(Modifier.padding(end = 16.dp)) {
                            when (state.tab) {
                                0, 1 -> Button(onClick = { activity.forms.transaction(null) }) { Text("+ Операция") }
                                3 -> Button(onClick = { activity.forms.wallet(null) }) { Text("+ Кошелёк") }
                            }
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
                )
            },
            bottomBar = {
                NavigationBar(containerColor = MaterialTheme.colorScheme.surface, tonalElevation = 0.dp) {
                    tabs.forEachIndexed { index, label ->
                        NavigationBarItem(
                            selected = state.tab == index,
                            onClick = { selectTab(index) },
                            icon = { Icon(painterResource(tabIcons[index]), contentDescription = null, modifier = Modifier.size(24.dp)) },
                            label = { Text(label, style = MaterialTheme.typography.labelSmall) },
                        )
                    }
                }
            },
        ) { padding ->
            Column(Modifier.fillMaxSize().padding(padding).imePadding()) {
                key(state.tab, dataRevision) {
                    Column(
                        Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        when (state.tab) {
                            0 -> Dashboard()
                            1 -> History(state)
                            2 -> Statistics(state.month)
                            3 -> Wallets()
                            4 -> Profile()
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun Dashboard() {
        val data = activity.data
        val current = YearMonth.now()
        val hidden = data.balanceHidden()
        val balance = FinanceData.objects(data.wallets()).sumOf { it.optDouble("balance", 0.0) }
        Column(
            Modifier.fillMaxWidth().background(
                Brush.linearGradient(listOf(colorResource(R.color.finance_brand), colorResource(R.color.finance_brand_light))),
                RoundedCornerShape(24.dp),
            ).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Общий баланс", Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                Button(
                    onClick = { activity.change { data.update { it.put("balanceHidden", !hidden) } } },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colorResource(R.color.finance_gold),
                        contentColor = MaterialTheme.colorScheme.onSurface,
                    ),
                ) { Text(if (hidden) "Показать" else "Скрыть") }
            }
            Text(if (hidden) "••••••" else activity.amount(balance),
                style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold)
            HorizontalDivider(color = colorResource(R.color.finance_brand_divider))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.weight(1f)) {
                    Text("Доходы за месяц", style = MaterialTheme.typography.bodySmall)
                    Text(if (hidden) "••••" else activity.amount(data.total("income", current)), fontWeight = FontWeight.Bold)
                }
                Column(Modifier.weight(1f)) {
                    Text("Расходы за месяц", style = MaterialTheme.typography.bodySmall)
                    Text(if (hidden) "••••" else activity.amount(data.total("expense", current)), fontWeight = FontWeight.Bold)
                }
            }
        }
        Panel {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Последние операции", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                FilledTonalButton(onClick = { selectTab(1) }) { Text("История") }
            }
            val entries = activity.sortedTransactions().take(4)
            if (entries.isEmpty()) Supporting("Добавьте первую операцию")
            entries.forEach { Operation(it) }
        }
        Panel {
            Heading("Доходы и расходы")
            Supporting("Последние 6 месяцев")
            Trends(current)
        }
        Panel {
            Heading("Регулярные операции")
            val count = FinanceData.objects(data.transactions()).count { it.optString("interval").isNotEmpty() }
            Supporting(if (count > 0) "Активных расписаний: $count" else "Регулярных операций пока нет")
            FilledTonalButton(onClick = activity.forms::schedules) { Text("Управление расписаниями") }
        }
    }

    @Composable
    private fun History(state: ScreenState) {
        var showTypes by remember { mutableStateOf(false) }
        var limit by remember(state) { mutableIntStateOf(40) }
        Panel {
            FilterChip(
                selected = !state.historyAll,
                onClick = { activity.historyAll = !state.historyAll; refresh() },
                label = { Text(if (state.historyAll) "Период: всё время" else "Период: ${state.month.format(monthFormat)}") },
            )
            if (!state.historyAll) MonthControls(state.month)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Тип операции", Modifier.weight(1f))
                FilterChip(
                    selected = state.historyFilter != 0,
                    onClick = { showTypes = true },
                    label = { Text(types[state.historyFilter]) },
                )
            }
            OutlinedTextField(
                value = state.query,
                onValueChange = { activity.historyQuery = it; refresh() },
                label = { Text("Название или категория") },
                shape = RoundedCornerShape(16.dp),
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (showTypes) {
            AlertDialog(onDismissRequest = { showTypes = false }, title = { Text("Тип операции") }, text = {
                Column {
                    types.forEachIndexed { index, label ->
                        Row(Modifier.fillMaxWidth().clickable {
                            activity.historyFilter = index
                            showTypes = false
                            refresh()
                        }, verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = state.historyFilter == index, onClick = null, modifier = Modifier.padding(12.dp))
                            Text(label)
                        }
                    }
                }
            }, confirmButton = { TextButton(onClick = { showTypes = false }) { Text("Закрыть") } })
        }
        val entries = activity.sortedTransactions().filter { item ->
            (state.historyAll || item.optString("date").startsWith(state.month.toString())) &&
                (state.historyFilter == 0 || item.optString("type") == FinanceData.TYPES[state.historyFilter - 1]) &&
                listOf("title", "category", "note", "subcategory").joinToString(" ") { item.optString(it) }
                    .contains(state.query.trim(), ignoreCase = true)
        }
        Panel {
            Heading("Операции")
            if (entries.isEmpty()) Supporting(if (state.query.isBlank()) "За выбранный период операций нет" else "Операции не найдены")
            entries.take(limit).forEach { Operation(it) }
            if (entries.size > limit) FilledTonalButton(onClick = { limit += 40 }) { Text("Показать ещё") }
        }
    }

    @Composable
    private fun Operation(item: JSONObject) {
        val type = item.optString("type")
        val color = when (type) {
            "expense" -> colorResource(R.color.finance_expense)
            "income" -> colorResource(R.color.finance_income)
            else -> MaterialTheme.colorScheme.primary
        }
        val badge = when (type) {
            "expense" -> R.color.finance_expense_container
            "income" -> R.color.finance_income_container
            else -> R.color.finance_selection
        }
        val sign = when (type) { "expense" -> "−"; "income" -> "+"; else -> "" }
        HorizontalDivider()
        Row(
            Modifier.fillMaxWidth().clickable { activity.forms.transaction(item) }.padding(vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(34.dp).background(colorResource(badge), RoundedCornerShape(12.dp)), contentAlignment = Alignment.Center) {
                Text(when (type) { "expense" -> "↗"; "income" -> "↙"; else -> "↔" }, color = color)
            }
            Column(Modifier.weight(1f)) {
                Text(item.optString("title").ifEmpty { item.optString("category").ifEmpty { "Перевод" } }, fontWeight = FontWeight.SemiBold)
                val date = LocalDate.parse(item.optString("date")).format(dayFormat)
                val subcategory = item.optString("subcategory")
                Supporting(if (subcategory.isEmpty()) date else "$date · $subcategory")
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(sign + activity.amount(item.optDouble("amount", 0.0)), color = color, fontWeight = FontWeight.SemiBold)
                val original = item.optString("originalCurrency", activity.data.currency())
                if (original != activity.data.currency() && item.has("originalAmount")) {
                    Supporting(FinanceActivity.format(item.optDouble("originalAmount", 0.0), original))
                }
            }
        }
    }

    @Composable
    private fun Statistics(month: YearMonth) {
        val data = activity.data
        val income = data.total("income", month)
        val expense = data.total("expense", month)
        val distribution = data.expenses(month)
        val ranked = distribution.entries.sortedByDescending { it.value }
        val budgets = data.budgets()
        val budgetNames = budgets.keys().asSequence().toList()
        val over = budgetNames.filter { (distribution[it] ?: 0.0) > budgets.optDouble(it, 0.0) }
        val green = colorResource(R.color.finance_income)
        val red = colorResource(R.color.finance_expense)
        val current = YearMonth.now()
        Panel {
            MonthControls(month)
            Amount("Доходы", income, green)
            Amount("Расходы", expense, red)
            Amount("Разница", income - expense)
        }
        Panel {
            Heading("Доходы и расходы")
            Trends(month)
        }
        Panel {
            Heading("Прогноз расходов на 3 месяца")
            val expected = data.projection(current)
            if (expected.all { it == 0.0 }) {
                Supporting("Добавьте расходы или регулярные платежи, чтобы получить прогноз")
            } else {
                val months = expected.indices.map { current.plusMonths(it + 1L) }
                TrendChart(months.map { it.format(shortMonth) }, expected, MaterialTheme.colorScheme.primary,
                    "График прогноза расходов")
                expected.forEachIndexed { index, value ->
                    Amount(months[index].format(monthFormat), value)
                    Supporting("Ориентир: ${activity.amount(value * (.86 - .02 * index))} — ${activity.amount(value * (1.18 + .03 * index))}")
                }
                Supporting("Оценка по недавним расходам, бюджету и расписанию платежей")
            }
        }
        Panel {
            Heading("Расходы по категориям")
            if (ranked.isEmpty()) Supporting("За этот месяц расходов нет")
            val total = distribution.values.sum()
            ranked.forEach { (name, value) ->
                Amount(name, value)
                Progress(value, total, "Доля расходов: $name")
            }
        }
        Panel {
            Heading("Месячные бюджеты")
            for (name in budgetNames) {
                val limit = budgets.optDouble(name, 0.0)
                val spent = distribution[name] ?: 0.0
                val exceeded = spent > limit
                Text("$name · ${activity.amount(spent)} / ${activity.amount(limit)}",
                    color = if (exceeded) red else MaterialTheme.colorScheme.onSurface)
                Progress(spent, limit, "Использование бюджета: $name", if (exceeded) red else MaterialTheme.colorScheme.primary)
            }
            if (budgets.length() == 0) Supporting("Лимиты по категориям ещё не заданы")
            FilledTonalButton(onClick = activity.forms::budget) { Text("Настроить бюджеты") }
        }
        Panel {
            Heading("Финансовое здоровье")
            val score = data.healthScore(month)
            if (score >= 0) Text("$score из 100", color = green, style = MaterialTheme.typography.titleLarge)
            Supporting(when {
                over.isNotEmpty() -> "Лимит превышен: ${over.joinToString()}. Проверьте расходы в этих категориях."
                income > 0 && expense > income -> "Расходы превысили доходы за месяц. Начните с самой крупной категории в списке выше."
                income > 0 && expense > 0 -> "После расходов осталось ${activity.amount(income - expense)}. Эту сумму можно учесть при планировании накоплений."
                ranked.isNotEmpty() -> "Самая крупная категория — ${ranked.first().key}. Установите для неё месячный лимит."
                else -> "Рекомендации появятся после добавления операций."
            })
        }
    }

    @Composable
    private fun Trends(end: YearMonth) {
        val months = (5L downTo 0L).map(end::minusMonths)
        val expenses = months.map { activity.data.total("expense", it) }.toDoubleArray()
        val income = months.map { activity.data.total("income", it) }.toDoubleArray()
        if (expenses.none { it > 0 } && income.none { it > 0 }) {
            Supporting("Здесь появится график после добавления доходов или расходов")
            return
        }
        val green = colorResource(R.color.finance_income)
        val red = colorResource(R.color.finance_expense)
        TrendChart(months.map { it.format(shortMonth) }, expenses, red,
            "График доходов и расходов по месяцам", income, green)
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Text("● Доходы", color = green)
            Text("● Расходы", color = red)
        }
    }

    @Composable
    private fun MonthControls(month: YearMonth) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            FilledTonalIconButton(onClick = { activity.month = month.minusMonths(1); refresh() },
                modifier = Modifier.semantics { contentDescription = "Предыдущий месяц" }) { Text("‹") }
            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                Text(month.format(monthFormat), fontWeight = FontWeight.SemiBold)
            }
            FilledTonalIconButton(onClick = { activity.month = month.plusMonths(1); refresh() },
                modifier = Modifier.semantics { contentDescription = "Следующий месяц" }) { Text("›") }
        }
    }

    @Composable
    private fun Wallets() {
        val wallets = FinanceData.objects(activity.data.wallets())
        if (wallets.isEmpty()) Panel { Supporting("Добавьте кошелёк, чтобы учитывать баланс и переводы") }
        wallets.forEach { item ->
            Panel {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Column(Modifier.weight(1f)) {
                        Heading(item.optString("name"))
                        val type = FinanceData.valueIndex(FinanceData.WALLET_KEYS, item.optString("type"), 5)
                        Supporting(FinanceData.WALLET_TYPES[type])
                    }
                    FilledTonalButton(onClick = { activity.forms.wallet(item) }) { Text("Изменить") }
                }
                val balance = item.optDouble("balance", 0.0)
                Text(activity.amount(balance), style = MaterialTheme.typography.headlineMedium,
                    color = if (balance < 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Bold)
                val limit = item.optDouble("limit", 0.0)
                if (limit > 0) Amount("Лимит", limit)
                val goal = item.optDouble("goalAmount", 0.0)
                if (goal > 0) {
                    Amount("Цель", goal)
                    Progress(balance, goal, "Прогресс накопления", colorResource(R.color.finance_income))
                    if (item.has("goalDate")) Supporting("Срок: ${item.optString("goalDate")}")
                }
                FinanceData.find(activity.data.wallets(), item.optString("parentWalletId"))?.let {
                    Supporting("Родительский кошелёк: ${it.optString("name")}")
                }
            }
        }
    }

    @Composable
    private fun Profile() {
        val data = activity.data
        val forms = activity.forms
        val hasPin = data.pin().isNotEmpty()
        SettingsGroup("Настройки") {
            ProfileAction("Валюта: ${data.currency()}", forms::currency)
            ProfileAction("Категории", forms::categories)
            ProfileAction("Конвертер валют", forms::convert)
            ProfileAction("Регулярные операции", forms::schedules)
        }
        SettingsGroup("Защита") {
            ProfileAction(if (hasPin) "Изменить PIN-код" else "Установить PIN-код", forms::pin)
            if (hasPin) ProfileAction("Отключить PIN-код", forms::removePin)
            if (data.usesDeviceLock()) {
                ListItem(headlineContent = { Supporting("Используется системная блокировка устройства") })
            }
            if (hasPin || data.usesDeviceLock()) ProfileAction("Заблокировать приложение", activity::lock)
        }
        SettingsGroup("Импорт и резервные копии") {
            ProfileAction("Импорт CSV или копии JSON", activity::openImport)
            ProfileAction("Экспорт CSV", activity::exportCsv)
            ProfileAction("Резервная копия JSON", activity::exportBackup)
        }
    }

    @Composable
    private fun Amount(label: String, value: Double, color: Color = MaterialTheme.colorScheme.onSurface) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(label, Modifier.weight(1f))
            Text(activity.amount(value), color = color, fontWeight = FontWeight.SemiBold)
        }
    }
}

private data class ScreenState(
    val tab: Int,
    val month: YearMonth,
    val historyAll: Boolean,
    val historyFilter: Int,
    val query: String,
)

@Composable
private fun Centered(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxSize().safeDrawingPadding().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
        content = content,
    )
}

@Composable
private fun LockContent(deviceLock: Boolean, confirmDevice: () -> Unit, unlock: (String) -> Boolean) {
    var pin by remember { mutableStateOf("") }
    var error by remember { mutableStateOf(false) }
    val submit = {
        if (!unlock(pin)) {
            error = true
            pin = ""
        }
    }
    Centered {
        Box(Modifier.size(64.dp).background(MaterialTheme.colorScheme.secondaryContainer, RoundedCornerShape(24.dp)),
            contentAlignment = Alignment.Center) {
            Icon(painterResource(R.drawable.ic_wallet), contentDescription = null, modifier = Modifier.size(32.dp),
                tint = MaterialTheme.colorScheme.primary)
        }
        Heading("Деньги под Контролем")
        if (deviceLock) {
            Button(onClick = confirmDevice) { Text("Разблокировать") }
        } else {
            OutlinedTextField(
                value = pin,
                onValueChange = { pin = it.filter(Char::isDigit).take(4); error = false },
                label = { Text("PIN-код приложения") },
                singleLine = true,
                isError = error,
                supportingText = if (error) ({ Text("Неверный PIN-код") }) else null,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { submit() }),
            )
            Button(onClick = submit, enabled = pin.length == 4) { Text("Войти") }
        }
    }
}

@Composable
private fun Panel(content: @Composable ColumnScope.() -> Unit) {
    OutlinedCard(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.outlinedCardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
    }
}

@Composable
private fun Heading(label: String) {
    Text(label, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
}

@Composable
private fun Supporting(label: String) {
    Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun SettingsGroup(title: String, content: @Composable ColumnScope.() -> Unit) {
    OutlinedCard(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.outlinedCardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        Column {
            Box(Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 4.dp)) {
                Text(title, Modifier.semantics { heading() }, color = MaterialTheme.colorScheme.primary,
                    style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            }
            content()
        }
    }
}

@Composable
private fun ProfileAction(label: String, action: () -> Unit) {
    ListItem(
        headlineContent = { Text(label) },
        trailingContent = { Text("›", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleLarge) },
        modifier = Modifier.clickable(onClick = action),
    )
}

@Composable
private fun Progress(value: Double, total: Double, label: String, tint: Color = MaterialTheme.colorScheme.primary) {
    val progress = if (total > 0) (value / total).coerceIn(0.0, 1.0).toFloat() else 0f
    LinearProgressIndicator(
        progress = { progress },
        modifier = Modifier.fillMaxWidth().height(6.dp).semantics { contentDescription = label },
        color = tint,
        trackColor = MaterialTheme.colorScheme.secondaryContainer,
    )
}

@Composable
private fun TrendChart(
    labels: List<String>,
    values: DoubleArray,
    tint: Color,
    description: String,
    comparison: DoubleArray? = null,
    comparisonTint: Color = tint,
) {
    val grid = MaterialTheme.colorScheme.outlineVariant
    val max = maxOf(1.0, values.maxOrNull() ?: 0.0, comparison?.maxOrNull() ?: 0.0)
    Canvas(Modifier.fillMaxWidth().height(116.dp).semantics { contentDescription = description }) {
        val inset = 8.dp.toPx()
        val width = (size.width - 2 * inset).coerceAtLeast(0f)
        val height = (size.height - 2 * inset).coerceAtLeast(0f)
        repeat(4) { index ->
            val y = inset + height * index / 3
            drawLine(grid, Offset(inset, y), Offset(inset + width, y), 1.dp.toPx())
        }
        fun drawSeries(series: DoubleArray, color: Color) {
            val points = series.mapIndexed { index, value ->
                Offset(inset + width * index / (series.size - 1).coerceAtLeast(1),
                    inset + height * (1 - value.coerceAtLeast(0.0) / max).toFloat())
            }
            points.zipWithNext().forEach { (start, end) -> drawLine(color, start, end, 2.dp.toPx()) }
            points.forEach { drawCircle(color, 3.dp.toPx(), it) }
        }
        drawSeries(values, tint)
        if (comparison != null) drawSeries(comparison, comparisonTint)
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        labels.forEach { Supporting(it) }
    }
}
