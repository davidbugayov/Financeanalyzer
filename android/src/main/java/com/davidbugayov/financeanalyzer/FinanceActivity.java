package com.davidbugayov.financeanalyzer;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.KeyguardManager;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.os.Bundle;
import android.text.Editable;
import android.text.InputFilter;
import android.text.TextWatcher;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.NumberFormat;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public final class FinanceActivity extends Activity {
    static final int INK = 0xff172c26;
    static final int MUTED = 0xff4e625a;
    static final int EMERALD = 0xff126b53;
    static final int PALE = 0xffe3efe8;
    static final int BACKGROUND = 0xfff5f6f2;
    static final int WHITE = Color.WHITE;
    static final int RED = 0xffa23645;
    private static final int OUTLINE = 0xffdae3db;
    private static final int BALANCE_SURFACE = 0xff103d32;
    private static final int BALANCE_MUTED = 0xffc7e2d6;
    private static final int UNLOCK = 1;
    private static final int EXPORT_FILE = 2;
    private static final int IMPORT_FILE = 3;
    private static final java.util.concurrent.Executor DATA_LOADER = java.util.concurrent.Executors.newSingleThreadExecutor();
    private static final String[] TAB_NAMES = {"Главная", "История", "Аналитика", "Кошельки", "Профиль"};
    private static final int[] TAB_ICONS = {R.drawable.ic_home, R.drawable.ic_history, R.drawable.ic_chart, R.drawable.ic_wallet, R.drawable.ic_profile};
    private static final Locale RU = new Locale("ru", "RU");
    private static final DateTimeFormatter MONTH = DateTimeFormatter.ofPattern("LLLL yyyy", RU);
    private static final DateTimeFormatter SHORT_MONTH = DateTimeFormatter.ofPattern("MMM", RU);
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d MMM yyyy", RU);

    FinanceData data;
    private FinanceForms forms;
    private int tab;
    private int historyFilter;
    private boolean historyAll = true;
    private String historyQuery = "";
    private YearMonth month = YearMonth.now();
    private String pendingExport;
    private boolean unlocked;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        if (state != null) {
            tab = state.getInt("tab");
            historyFilter = state.getInt("historyFilter");
            historyAll = state.getBoolean("historyAll", true);
            historyQuery = state.getString("historyQuery", "");
            month = YearMonth.parse(state.getString("month", YearMonth.now().toString()));
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(0, this::navigateBack);
        }
        openData();
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        state.putInt("tab", tab);
        state.putInt("historyFilter", historyFilter);
        state.putBoolean("historyAll", historyAll);
        state.putString("historyQuery", historyQuery);
        state.putString("month", month.toString());
        super.onSaveInstanceState(state);
    }

    private void openData() {
        LinearLayout loading = column();
        loading.setGravity(Gravity.CENTER);
        loading.addView(text("Загрузка данных…", 17, MUTED, false));
        showRoot(loading);
        DATA_LOADER.execute(() -> {
            try {
                FinanceData loaded = new FinanceData(getApplicationContext());
                loaded.processRecurring(LocalDate.now());
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    data = loaded;
                    forms = new FinanceForms(this);
                    if (unlocked || (data.pin().isEmpty() && !data.usesDeviceLock())) {
                        unlocked = true;
                        render();
                    } else {
                        showLock();
                    }
                });
            } catch (Exception failure) {
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    LinearLayout error = column();
                    error.setGravity(Gravity.CENTER);
                    error.setPadding(dp(24), dp(24), dp(24), dp(24));
                    error.addView(text("Не удалось загрузить данные", 21, INK, true));
                    error.addView(text("Старая база сохранена. Можно повторить загрузку.", 15, MUTED, false));
                    error.addView(action("Повторить", true, this::openData));
                    showRoot(error);
                });
            }
        });
    }

    private void showLock() {
        LinearLayout screen = column();
        screen.setGravity(Gravity.CENTER);
        screen.setPadding(dp(24), dp(24), dp(24), dp(24));
        TextView title = text("Деньги под Контролем", 24, INK, true);
        title.setGravity(Gravity.CENTER);
        screen.addView(title);
        if (data.usesDeviceLock()) {
            screen.addView(action("Разблокировать", true, this::confirmDeviceUnlock));
        } else {
            TextView subtitle = text("Введите PIN-код приложения", 15, MUTED, false);
            subtitle.setGravity(Gravity.CENTER);
            screen.addView(subtitle);
            spacer(screen, 8);
            EditText pin = field("PIN-код", "", InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
            pin.setFilters(new InputFilter[]{new InputFilter.LengthFilter(4)});
            pin.setGravity(Gravity.CENTER);
            screen.addView(pin, new LinearLayout.LayoutParams(dp(180), dp(56)));
            Runnable submit = () -> {
                if (data.pin().contentEquals(pin.getText())) {
                    ((android.view.inputmethod.InputMethodManager) getSystemService(INPUT_METHOD_SERVICE))
                            .hideSoftInputFromWindow(pin.getWindowToken(), 0);
                    unlocked = true;
                    render();
                } else {
                    pin.setError("Неверный PIN-код");
                    pin.setText("");
                }
            };
            pin.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_DONE);
            pin.setOnEditorActionListener((view, action, event) -> { submit.run(); return true; });
            screen.addView(action("Войти", true, submit));
        }
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.addView(screen);
        showRoot(scroll);
    }

    private void confirmDeviceUnlock() {
        Intent unlock = getSystemService(KeyguardManager.class).createConfirmDeviceCredentialIntent(
                "Деньги под Контролем", "Подтвердите доступ к данным приложения");
        if (unlock == null) {
            toast("Настройте блокировку устройства, чтобы открыть приложение");
            return;
        }
        startActivityForResult(unlock, UNLOCK);
    }

    void render() {
        if (!unlocked) return;
        LinearLayout root = column();
        root.addView(header());
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);
        LinearLayout body = column();
        body.setPadding(dp(16), dp(16), dp(16), dp(20));
        scroll.addView(body);
        root.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        switch (tab) {
            case 1: history(body); break;
            case 2: statistics(body); break;
            case 3: wallets(body); break;
            case 4: profile(body); break;
            default: dashboard(body);
        }
        divider(root, OUTLINE);
        root.addView(navigation());
        showRoot(root);
    }

    private View header() {
        LinearLayout header = row();
        header.setPadding(dp(16), dp(8), dp(16), dp(6));
        String title = tab == 0 ? "Деньги под Контролем" : TAB_NAMES[tab];
        TextView heading = text(title, 24, INK, true);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) heading.setAccessibilityHeading(true);
        header.addView(heading, weight());
        if (tab == 0 || tab == 1) header.addView(action("+ Операция", true, () -> forms.transaction(null)));
        if (tab == 3) header.addView(action("+ Кошелёк", true, () -> forms.wallet(null)));
        return header;
    }

    private View navigation() {
        LinearLayout bar = row();
        bar.setBackgroundColor(WHITE);
        bar.setPadding(dp(4), dp(5), dp(4), dp(5));
        for (int i = 0; i < TAB_NAMES.length; i++) {
            int target = i;
            boolean selected = i == tab;
            LinearLayout button = column();
            button.setGravity(Gravity.CENTER);
            button.setMinimumHeight(dp(56));
            button.setBackground(ripple(WHITE, 14));
            button.setContentDescription(TAB_NAMES[i]);
            button.setSelected(selected);
            button.setFocusable(true);
            button.setOnClickListener(v -> {
                if (tab == target) return;
                tab = target;
                render();
            });
            FrameLayout iconSlot = new FrameLayout(this);
            if (selected) iconSlot.setBackground(background(PALE, 16));
            ImageView icon = new ImageView(this);
            icon.setImageResource(TAB_ICONS[i]);
            icon.setImageTintList(ColorStateList.valueOf(selected ? EMERALD : MUTED));
            TextView title = text(TAB_NAMES[i], 11, selected ? EMERALD : MUTED, selected);
            icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            title.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            title.setGravity(Gravity.CENTER);
            iconSlot.addView(icon, new FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER));
            button.addView(iconSlot, new LinearLayout.LayoutParams(dp(44), dp(30)));
            button.addView(title);
            bar.addView(button, weight());
        }
        return bar;
    }

    private void dashboard(LinearLayout body) {
        double balance = 0;
        for (JSONObject wallet : FinanceData.objects(data.wallets())) balance += wallet.optDouble("balance", 0);
        LinearLayout summary = card(body, BALANCE_SURFACE);
        GradientDrawable balanceBackground = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR, new int[]{BALANCE_SURFACE, 0xff17624d});
        balanceBackground.setCornerRadius(dp(24));
        summary.setBackground(balanceBackground);
        boolean hidden = data.balanceHidden();
        LinearLayout top = row();
        top.addView(text("Общий баланс", 15, BALANCE_MUTED, true), weight());
        Button hide = action(hidden ? "Показать" : "Скрыть", false,
                () -> change(() -> data.update(state -> state.put("balanceHidden", !hidden))));
        hide.setContentDescription(hidden ? "Показать баланс" : "Скрыть баланс");
        hide.setBackground(ripple(0xff286e5a, 14));
        hide.setTextColor(WHITE);
        top.addView(hide);
        summary.addView(top);
        summary.addView(text(hidden ? "••••••" : amount(balance), 38, WHITE, true));
        spacer(summary, 16);
        divider(summary, 0xff498475);
        YearMonth current = YearMonth.now();
        LinearLayout scores = row();
        scores.setGravity(Gravity.TOP);
        scores.addView(metric("Доходы за месяц", data.total("income", current), hidden), weight());
        scores.addView(metric("Расходы за месяц", data.total("expense", current), hidden), weight());
        summary.addView(scores);
        LinearLayout recent = card(body, WHITE);
        LinearLayout recentHeader = row();
        recentHeader.addView(text("Последние операции", 20, INK, true), weight());
        recentHeader.addView(action("История", false, () -> { tab = 1; render(); }));
        recent.addView(recentHeader);
        List<JSONObject> entries = sortedTransactions();
        if (entries.isEmpty()) addText(recent, "Добавьте первую операцию", 15, MUTED, false, 8);
        for (JSONObject item : entries.subList(0, Math.min(4, entries.size()))) transactionRow(recent, item);
        LinearLayout trend = card(body, WHITE);
        trend.addView(text("Доходы и расходы", 20, INK, true));
        addText(trend, "Последние 6 месяцев", 14, MUTED, false, 3);
        chartHistory(trend, YearMonth.now());
        LinearLayout upcoming = card(body, WHITE);
        upcoming.addView(text("Регулярные операции", 20, INK, true));
        long schedules = FinanceData.objects(data.transactions()).stream().filter(entry -> !entry.optString("interval").isEmpty()).count();
        addText(upcoming, schedules > 0 ? "Активных расписаний: " + schedules : "Регулярных операций пока нет", 14, MUTED, false, 5);
        upcoming.addView(action("Управление расписаниями", false, forms::schedules));
    }

    private View metric(String label, double value, boolean hidden) {
        LinearLayout tile = column();
        tile.setPadding(0, dp(12), dp(8), dp(2));
        tile.addView(text(label, 13, BALANCE_MUTED, false));
        addText(tile, hidden ? "••••" : amount(value), 18, WHITE, true, 2);
        return tile;
    }

    private void history(LinearLayout body) {
        LinearLayout filters = card(body, WHITE);
        filters.addView(action(historyAll ? "Период: всё время" : "Период: " + month.format(MONTH), false, () -> {
            historyAll = !historyAll;
            render();
        }));
        if (!historyAll) monthControls(filters);
        String[] types = {"Все операции", "Расходы", "Доходы", "Переводы"};
        LinearLayout header = row();
        TextView filter = text("Тип операции", 14, MUTED, true);
        header.addView(filter, weight());
        header.addView(action(types[historyFilter], false, () -> new AlertDialog.Builder(this).setTitle("Тип операции")
                .setSingleChoiceItems(types, historyFilter, (dialog, selection) -> {
                    historyFilter = selection;
                    dialog.dismiss();
                    render();
                }).show()));
        filters.addView(header);
        spacer(filters, 8);
        EditText search = field("Название или категория", historyQuery, InputType.TYPE_CLASS_TEXT);
        search.setSingleLine(true);
        search.setPadding(dp(12), dp(10), dp(12), dp(10));
        GradientDrawable searchBackground = background(BACKGROUND, 14);
        searchBackground.setStroke(dp(1), OUTLINE);
        search.setBackground(searchBackground);
        filters.addView(search);
        LinearLayout list = card(body, WHITE);
        list.addView(text("Операции", 20, INK, true));
        addText(list, "Нажмите на операцию, чтобы изменить её", 13, MUTED, false, 4);
        LinearLayout results = column();
        list.addView(results);
        List<JSONObject> entries = sortedTransactions();
        showHistoryResults(results, entries, historyQuery.trim().toLowerCase(RU), 40);
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence value, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence value, int start, int before, int count) {
                historyQuery = value.toString();
                showHistoryResults(results, entries, historyQuery.trim().toLowerCase(RU), 40);
            }
            @Override public void afterTextChanged(Editable value) {}
        });
    }

    private void showHistoryResults(LinearLayout results, List<JSONObject> entries, String query, int limit) {
        results.removeAllViews();
        int visible = 0;
        for (JSONObject item : entries) {
            if (!historyAll && !item.optString("date").startsWith(month.toString())) continue;
            if (historyFilter != 0 && !FinanceData.TYPES[historyFilter - 1].equals(item.optString("type"))) continue;
            String terms = item.optString("title") + " " + item.optString("category") + " " + item.optString("note") + " " + item.optString("subcategory");
            if (!terms.toLowerCase(RU).contains(query)) continue;
            if (++visible > limit) {
                results.addView(action("Показать ещё", false, () -> showHistoryResults(results, entries, query, limit + 40)));
                break;
            }
            transactionRow(results, item);
        }
        if (visible == 0) addText(results, query.isEmpty() ? "За выбранный период операций нет" : "Операции не найдены", 15, MUTED, false, 10);
    }

    List<JSONObject> sortedTransactions() {
        List<JSONObject> entries = FinanceData.objects(data.transactions());
        entries.sort(Comparator.comparing((JSONObject item) -> item.optString("date")).reversed());
        return entries;
    }

    private void transactionRow(LinearLayout card, JSONObject item) {
        divider(card, OUTLINE);
        LinearLayout line = row();
        line.setPadding(dp(4), dp(11), dp(4), dp(11));
        line.setMinimumHeight(dp(60));
        line.setBackground(ripple(WHITE, 12));
        line.setOnClickListener(v -> forms.transaction(item));
        line.setFocusable(true);
        String category = item.optString("category");
        String title = item.optString("title");
        String type = item.optString("type");
        if (title.isEmpty()) title = category.isEmpty() ? "Перевод" : category;
        LinearLayout desc = column();
        desc.addView(text(title, 15, INK, true));
        String meta = LocalDate.parse(item.optString("date")).format(DAY);
        String subtitle = item.optString("subcategory");
        if (!subtitle.isEmpty()) meta += " · " + subtitle;
        addText(desc, meta, 12, MUTED, false, 3);
        line.addView(desc, weight());
        LinearLayout numbers = column();
        numbers.setGravity(Gravity.END);
        numbers.setPadding(dp(8), 0, 0, 0);
        boolean expense = "expense".equals(type);
        boolean income = "income".equals(type);
        numbers.addView(text((expense ? "−" : income ? "+" : "") + amount(item.optDouble("amount", 0)), 15,
                expense ? RED : income ? EMERALD : INK, true));
        String original = item.optString("originalCurrency", data.currency());
        if (!original.equals(data.currency()) && item.has("originalAmount")) {
            addText(numbers, format(item.optDouble("originalAmount", 0), original), 12, MUTED, false, 3);
        }
        line.addView(numbers);
        TextView chevron = text("›", 22, MUTED, false);
        chevron.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        chevron.setPadding(dp(8), 0, 0, 0);
        line.addView(chevron);
        card.addView(line);
    }

    private void statistics(LinearLayout body) {
        LinearLayout overview = card(body, WHITE);
        monthControls(overview);
        double income = data.total("income", month);
        double expenses = data.total("expense", month);
        amountRow(overview, "Доходы", income, EMERALD);
        amountRow(overview, "Расходы", expenses, RED);
        amountRow(overview, "Разница", income - expenses, INK);
        LinearLayout history = card(body, WHITE);
        history.addView(text("Доходы и расходы", 20, INK, true));
        chartHistory(history, month);
        LinearLayout forecast = card(body, WHITE);
        forecast.addView(text("Прогноз расходов на 3 месяца", 20, INK, true));
        YearMonth current = YearMonth.now();
        double[] expected = data.projection(current);
        if (expected[0] == 0 && expected[1] == 0 && expected[2] == 0) {
            addText(forecast, "Добавьте расходы или регулярные платежи, чтобы получить прогноз", 14, MUTED, false, 6);
        } else {
            String[] labels = new String[3];
            for (int i = 0; i < expected.length; i++) {
                labels[i] = current.plusMonths(i + 1).format(SHORT_MONTH);
            }
            forecast.addView(new FinanceChart(this, labels, expected, null), chartHeight());
            for (int i = 0; i < expected.length; i++) {
                amountRow(forecast, current.plusMonths(i + 1).format(MONTH), expected[i], INK);
                double lower = expected[i] * (.86 - .02 * i);
                double upper = expected[i] * (1.18 + .03 * i);
                addText(forecast, "Ориентир: " + amount(lower) + " — " + amount(upper), 13, MUTED, false, 0);
            }
            addText(forecast, "Оценка по недавним расходам, бюджету и расписанию платежей", 13, MUTED, false, 8);
        }
        LinearLayout categories = card(body, WHITE);
        categories.addView(text("Расходы по категориям", 20, INK, true));
        Map<String, Double> distribution = data.expenses(month);
        if (distribution.isEmpty()) addText(categories, "За этот месяц расходов нет", 14, MUTED, false, 6);
        List<Map.Entry<String, Double>> ranked = new ArrayList<>(distribution.entrySet());
        ranked.sort(Map.Entry.comparingByValue(Comparator.reverseOrder()));
        for (Map.Entry<String, Double> entry : ranked) amountRow(categories, entry.getKey(), entry.getValue(), INK);
        LinearLayout budgets = card(body, WHITE);
        budgets.addView(text("Месячные бюджеты", 20, INK, true));
        List<String> over = new ArrayList<>();
        java.util.Iterator<String> limits = data.budgets().keys();
        while (limits.hasNext()) {
            String name = limits.next();
            double limit = data.budgets().optDouble(name, 0);
            double spent = distribution.getOrDefault(name, 0.0);
            if (spent > limit) over.add(name);
            addText(budgets, name + " · " + amount(spent) + " / " + amount(limit), 15, spent > limit ? RED : INK, false, 8);
            android.widget.ProgressBar progress = new android.widget.ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
            progress.setMax(100);
            progress.setProgress(limit <= 0 ? 0 : (int) Math.min(100, Math.round(100 * spent / limit)));
            progress.setProgressTintList(ColorStateList.valueOf(spent > limit ? RED : EMERALD));
            progress.setContentDescription("Использование бюджета: " + name);
            budgets.addView(progress, new LinearLayout.LayoutParams(-1, dp(12)));
        }
        if (data.budgets().length() == 0) addText(budgets, "Лимиты по категориям ещё не заданы", 14, MUTED, false, 6);
        budgets.addView(action("Настроить бюджеты", false, forms::budget));
        LinearLayout advice = card(body, WHITE);
        advice.addView(text("Финансовое здоровье", 20, INK, true));
        int score = data.healthScore(month);
        if (score >= 0) addText(advice, score + " из 100", 25, EMERALD, true, 6);
        String tip;
        if (!over.isEmpty()) tip = "Лимит превышен: " + android.text.TextUtils.join(", ", over) + ". Проверьте расходы в этих категориях.";
        else if (income > 0 && expenses > income) tip = "Расходы превысили доходы за месяц. Начните с самой крупной категории в списке выше.";
        else if (income > 0 && expenses > 0) tip = "После расходов осталось " + amount(income - expenses) + ". Эту сумму можно учесть при планировании накоплений.";
        else if (!ranked.isEmpty()) tip = "Самая крупная категория — " + ranked.get(0).getKey() + ". Установите для неё месячный лимит.";
        else tip = "Рекомендации появятся после добавления операций.";
        addText(advice, tip, 15, MUTED, false, 6);
    }

    private void chartHistory(LinearLayout card, YearMonth end) {
        double[] expenses = new double[6];
        double[] income = new double[6];
        String[] labels = new String[6];
        boolean hasActivity = false;
        for (int i = 0; i < labels.length; i++) {
            YearMonth month = end.minusMonths(5 - i);
            labels[i] = month.format(SHORT_MONTH);
            expenses[i] = data.total("expense", month);
            income[i] = data.total("income", month);
            hasActivity |= expenses[i] > 0 || income[i] > 0;
        }
        if (!hasActivity) {
            addText(card, "Здесь появится график после добавления доходов или расходов", 14, MUTED, false, 8);
            return;
        }
        card.addView(new FinanceChart(this, labels, expenses, income), chartHeight());
        LinearLayout legend = row();
        legend.addView(text("● Доходы", 13, EMERALD, true), weight());
        legend.addView(text("● Расходы", 13, RED, true), weight());
        card.addView(legend);
    }

    private LinearLayout.LayoutParams chartHeight() {
        return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(150));
    }

    private void monthControls(LinearLayout group) {
        LinearLayout controls = row();
        TextView label = text(month.format(MONTH), 17, INK, true);
        label.setGravity(Gravity.CENTER);
        Button previous = action("‹", false, () -> { month = month.minusMonths(1); render(); });
        previous.setTextSize(24);
        previous.setContentDescription("Предыдущий месяц");
        Button next = action("›", false, () -> { month = month.plusMonths(1); render(); });
        next.setTextSize(24);
        next.setContentDescription("Следующий месяц");
        controls.addView(previous, new LinearLayout.LayoutParams(dp(50), dp(48)));
        controls.addView(label, weight());
        controls.addView(next, new LinearLayout.LayoutParams(dp(50), dp(48)));
        group.addView(controls);
    }

    private void wallets(LinearLayout body) {
        if (data.wallets().length() == 0) {
            LinearLayout empty = card(body, WHITE);
            empty.addView(text("Кошельков пока нет", 20, INK, true));
            addText(empty, "Добавьте счёт, карту или наличные, чтобы видеть остатки", 14, MUTED, false, 6);
            return;
        }
        for (JSONObject item : FinanceData.objects(data.wallets())) {
            LinearLayout wallet = card(body, WHITE);
            LinearLayout head = row();
            LinearLayout name = column();
            int type = FinanceData.valueIndex(FinanceData.WALLET_KEYS, item.optString("type"), 5);
            name.addView(text(item.optString("name"), 20, INK, true));
            addText(name, FinanceData.WALLET_TYPES[type], 14, MUTED, false, 3);
            head.addView(name, weight());
            head.addView(action("Изменить", false, () -> forms.wallet(item)));
            wallet.addView(head);
            addText(wallet, amount(item.optDouble("balance", 0)), 30, EMERALD, true, 14);
            if (item.optDouble("limit", 0) > 0) amountRow(wallet, "Лимит", item.optDouble("limit"), INK);
            if (item.optDouble("goalAmount", 0) > 0) {
                amountRow(wallet, "Цель", item.optDouble("goalAmount"), INK);
                if (item.has("goalDate")) addText(wallet, "Срок: " + item.optString("goalDate"), 13, MUTED, false, 4);
            }
            JSONObject parent = FinanceData.find(data.wallets(), item.optString("parentWalletId"));
            if (parent != null) addText(wallet, "Родительский кошелёк: " + parent.optString("name"), 13, MUTED, false, 4);
        }
    }

    private void profile(LinearLayout body) {
        LinearLayout preferences = card(body, WHITE);
        preferences.addView(text("Настройки", 20, INK, true));
        preferences.addView(action("Валюта: " + data.currency(), false, forms::currency));
        preferences.addView(action("Категории", false, forms::categories));
        preferences.addView(action("Конвертер валют", false, forms::convert));
        preferences.addView(action("Регулярные операции", false, forms::schedules));
        LinearLayout security = card(body, WHITE);
        security.addView(text("Защита", 20, INK, true));
        security.addView(action(data.pin().isEmpty() ? "Установить PIN-код" : "Изменить PIN-код", false, forms::pin));
        if (!data.pin().isEmpty()) security.addView(action("Отключить PIN-код", false, forms::removePin));
        if (data.usesDeviceLock()) addText(security, "Используется системная блокировка устройства", 14, MUTED, false, 4);
        if (!data.pin().isEmpty() || data.usesDeviceLock()) security.addView(action("Заблокировать приложение", false, () -> {
            unlocked = false;
            showLock();
        }));
        LinearLayout files = card(body, WHITE);
        files.addView(text("Импорт и резервные копии", 20, INK, true));
        files.addView(action("Импорт CSV или копии JSON", false, this::openImport));
        files.addView(action("Экспорт CSV", false, () -> export("text/csv", "finance-operations.csv", FinanceFiles.csv(data))));
        files.addView(action("Резервная копия JSON", false, () -> {
            try {
                export("application/json", "finance-backup.json", data.backup().toString(2));
            } catch (Exception failure) { toast("Не удалось создать копию"); }
        }));
    }

    private void openImport() {
        startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE), IMPORT_FILE);
    }

    private void export(String type, String name, String content) {
        pendingExport = content;
        startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT).setType(type)
                .addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_TITLE, name), EXPORT_FILE);
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent result) {
        super.onActivityResult(requestCode, resultCode, result);
        if (requestCode == UNLOCK && resultCode == RESULT_OK) {
            unlocked = true;
            render();
        }
        if (requestCode == EXPORT_FILE) {
            String content = pendingExport;
            pendingExport = null;
            if (resultCode != RESULT_OK || result == null || content == null) return;
            try (OutputStream output = getContentResolver().openOutputStream(result.getData())) {
                if (output == null) throw new IOException("No output stream");
                output.write(content.getBytes(StandardCharsets.UTF_8));
                toast("Файл сохранён");
            } catch (IOException failure) { toast("Не удалось сохранить файл"); }
        }
        if (requestCode == IMPORT_FILE && resultCode == RESULT_OK && result != null) {
            try (InputStream input = getContentResolver().openInputStream(result.getData())) {
                if (input == null) throw new IOException("No input stream");
                String content = FinanceFiles.read(input);
                if (content.trim().startsWith("{")) {
                    new AlertDialog.Builder(this).setTitle("Восстановить резервную копию?")
                            .setMessage("Операции, кошельки и бюджеты будут заменены данными из файла.")
                            .setNegativeButton("Отмена", null)
                            .setPositiveButton("Восстановить", (dialog, button) -> change(() -> data.restore(new JSONObject(content)))).show();
                } else {
                    forms.importCsv(content);
                }
            } catch (Exception failure) { toast("Не удалось прочитать файл"); }
        }
    }

    private void navigateBack() {
        if (unlocked && tab != 0) { tab = 0; render(); }
        else finish();
    }

    @SuppressLint("GestureBackNavigation") // Android 13 and later use the platform dispatcher registered in onCreate.
    @Override public void onBackPressed() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) navigateBack();
        else super.onBackPressed();
    }

    private void showRoot(View content) {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(BACKGROUND);
        root.addView(content, new FrameLayout.LayoutParams(-1, -1));
        root.setOnApplyWindowInsetsListener((view, insets) -> {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Insets space = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
                view.setPadding(space.left, space.top, space.right, space.bottom);
                WindowInsetsController controller = view.getWindowInsetsController();
                if (controller != null) {
                    int appearance = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                            | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                    controller.setSystemBarsAppearance(appearance, appearance);
                }
            } else {
                view.setPadding(insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(),
                        insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom());
            }
            return insets;
        });
        setContentView(root);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1 && Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            getWindow().setNavigationBarColor(BACKGROUND);
            View decor = getWindow().getDecorView();
            decor.setSystemUiVisibility(decor.getSystemUiVisibility() | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        }
    }

    private void amountRow(LinearLayout parent, String label, double amount, int color) {
        LinearLayout row = row();
        row.setPadding(0, dp(8), 0, dp(4));
        row.addView(text(label, 15, MUTED, false), weight());
        row.addView(text(amount(amount), 15, color, true));
        parent.addView(row);
    }

    int dp(float value) { return Math.round(value * getResources().getDisplayMetrics().density); }
    LinearLayout column() { LinearLayout view = new LinearLayout(this); view.setOrientation(LinearLayout.VERTICAL); return view; }
    LinearLayout row() { LinearLayout view = new LinearLayout(this); view.setGravity(Gravity.CENTER_VERTICAL); return view; }
    LinearLayout.LayoutParams weight() { return new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1); }

    TextView text(String value, int size, int color, boolean bold) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(color);
        if (bold) view.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        return view;
    }

    void addText(LinearLayout parent, String value, int size, int color, boolean bold, int margin) {
        TextView view = text(value, size, color, bold);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = dp(margin);
        parent.addView(view, params);
    }

    LinearLayout card(LinearLayout body, int color) {
        LinearLayout view = column();
        view.setPadding(dp(16), dp(16), dp(16), dp(16));
        GradientDrawable surface = background(color, 24);
        if (color == WHITE) surface.setStroke(dp(1), OUTLINE);
        view.setBackground(surface);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.bottomMargin = dp(12);
        body.addView(view, params);
        return view;
    }

    void spacer(LinearLayout parent, int height) { parent.addView(new View(this), new LinearLayout.LayoutParams(1, dp(height))); }

    private void divider(LinearLayout parent, int color) {
        View divider = new View(this);
        divider.setBackgroundColor(color);
        parent.addView(divider, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)));
    }

    private GradientDrawable background(int color, int radius) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(radius));
        return shape;
    }

    private RippleDrawable ripple(int color, int radius) {
        return new RippleDrawable(ColorStateList.valueOf(0x25000000), background(color, radius), null);
    }

    Button action(String title, boolean primary, Runnable click) {
        Button button = new Button(this);
        button.setText(title);
        button.setAllCaps(false);
        button.setTextColor(primary ? WHITE : EMERALD);
        button.setTextSize(14);
        button.setMinHeight(dp(48));
        button.setMinWidth(dp(46));
        button.setMinimumWidth(dp(46));
        button.setPadding(dp(12), dp(6), dp(12), dp(6));
        button.setBackground(ripple(primary ? EMERALD : PALE, 14));
        button.setOnClickListener(v -> click.run());
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-2, -2);
        params.setMargins(dp(2), dp(4), dp(2), dp(4));
        button.setLayoutParams(params);
        return button;
    }

    EditText field(String hint, String initial, int inputType) {
        EditText field = new EditText(this);
        field.setTextSize(16);
        field.setTextColor(INK);
        field.setHintTextColor(MUTED);
        field.setHint(hint);
        field.setText(initial);
        field.setInputType(inputType);
        field.setMinHeight(dp(48));
        return field;
    }

    void toast(String message) { Toast.makeText(this, message, Toast.LENGTH_LONG).show(); }
    String amount(double value) { return format(value, data.currency()); }
    static String format(double value, String code) {
        NumberFormat number = NumberFormat.getNumberInstance(RU);
        number.setMaximumFractionDigits(2);
        return number.format(value) + " " + FinanceData.symbol(code);
    }

    interface Change { void run() throws Exception; }

    boolean change(Change change) {
        try {
            change.run();
            render();
            return true;
        } catch (Exception invalid) {
            toast("Не удалось сохранить изменения. Проверьте введённые данные.");
            return false;
        }
    }
}
