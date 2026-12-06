package com.davidbugayov.financeanalyzer;

import android.app.AlertDialog;
import android.app.DatePickerDialog;
import android.text.InputFilter;
import android.text.InputType;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;

import org.json.JSONArray;
import org.json.JSONObject;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

final class FinanceForms {
    private static final int TEXT = InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES;
    private static final int MONEY = InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL | InputType.TYPE_NUMBER_FLAG_SIGNED;
    private static final int PIN = InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD;

    private final FinanceActivity activity;
    private final FinanceData data;

    FinanceForms(FinanceActivity activity) {
        this.activity = activity;
        data = activity.data;
    }

    void transaction(JSONObject previous) {
        List<JSONObject> wallets = FinanceData.objects(data.wallets());
        if (wallets.isEmpty()) { activity.toast("Сначала добавьте кошелёк"); return; }
        JSONObject old = previous == null ? new JSONObject() : previous;
        LinearLayout form = form();
        String[] names = wallets.stream().map(wallet -> wallet.optString("name")).toArray(String[]::new);
        Spinner type = select(form, "Тип", FinanceData.TYPE_LABELS, FinanceData.valueIndex(FinanceData.TYPES, old.optString("type"), 0));
        Spinner source = select(form, "Кошелёк", names, walletIndex(wallets, old.optString("walletId")));
        LinearLayout targetRow = activity.column();
        form.addView(targetRow);
        Spinner target = select(targetRow, "Кошелёк назначения", names, walletIndex(wallets, old.optString("targetWalletId")));
        LinearLayout categoryRow = activity.column();
        form.addView(categoryRow);
        Spinner category = select(categoryRow, "Категория", new String[0], 0);
        EditText subcategory = input(categoryRow, "Подкатегория", old.optString("subcategory"), TEXT);
        EditText title = input(form, "Название", old.optString("title"), TEXT);
        EditText note = input(form, "Заметка", old.optString("note"), TEXT);
        EditText amount = input(form, "Сумма", stringAmount(old, "originalAmount", "amount"), MONEY);
        Spinner currency = select(form, "Валюта", FinanceData.CURRENCIES,
                FinanceData.valueIndex(FinanceData.CURRENCIES, old.optString("originalCurrency", data.currency()), 0));
        EditText date = date(form, "Дата", old.optString("date", LocalDate.now().toString()));
        Spinner recurrence = select(form, "Повтор", FinanceData.INTERVAL_LABELS,
                FinanceData.valueIndex(FinanceData.INTERVALS, old.optString("interval"), 0));
        EditText endDate = date(form, "Дата окончания повтора (необязательно)", old.optString("endDate"));
        type.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                boolean transfer = position == 2;
                targetRow.setVisibility(transfer ? View.VISIBLE : View.GONE);
                categoryRow.setVisibility(transfer ? View.GONE : View.VISIBLE);
                String[] categories = categoriesFor(FinanceData.TYPES[position]);
                setOptions(category, categories, FinanceData.valueIndex(categories, old.optString("category"), 0));
            }
            @Override public void onNothingSelected(AdapterView<?> parent) {}
        });
        AlertDialog dialog = editor(previous == null ? "Новая операция" : "Операция", form);
        if (previous != null) dialog.setButton(AlertDialog.BUTTON_NEUTRAL, "Удалить", (d, which) ->
                new AlertDialog.Builder(activity).setTitle("Удалить операцию?")
                        .setNegativeButton("Отмена", null)
                        .setPositiveButton("Удалить", (dd, button) -> activity.change(() -> data.deleteTransaction(old.optString("id")))).show());
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            boolean saved = activity.change(() -> {
                int selected = type.getSelectedItemPosition();
                boolean transfer = selected == 2;
                String sourceId = wallets.get(source.getSelectedItemPosition()).optString("id");
                String targetId = transfer ? wallets.get(target.getSelectedItemPosition()).optString("id") : "";
                if (transfer && sourceId.equals(targetId)) throw new IllegalArgumentException("Same wallet");
                double original = value(amount);
                if (original <= 0) throw new IllegalArgumentException("Expected positive amount");
                String originalCurrency = selected(currency);
                LocalDate day = LocalDate.parse(valueOf(date));
                JSONObject item = new JSONObject(old.toString())
                        .put("id", old.optString("id", FinanceData.id()))
                        .put("amount", FinanceData.convert(original, originalCurrency, data.currency()))
                        .put("originalAmount", original).put("originalCurrency", originalCurrency)
                        .put("type", FinanceData.TYPES[selected]).put("walletId", sourceId).put("targetWalletId", targetId)
                        .put("category", transfer ? "Перевод" : selected(category))
                        .put("title", valueOf(title)).put("note", valueOf(note))
                        .put("subcategory", transfer ? "" : valueOf(subcategory)).put("date", day.toString());
                if (!sourceId.equals(old.optString("walletId"))) item.remove("historicalWithoutBalance");
                String interval = FinanceData.INTERVALS[recurrence.getSelectedItemPosition()];
                if (interval.isEmpty()) {
                    item.remove("interval");
                    item.remove("nextDate");
                } else {
                    LocalDate next = FinanceData.nextDate(day, interval);
                    if (interval.equals(old.optString("interval")) && day.toString().equals(old.optString("date")) && old.has("nextDate")) {
                        next = LocalDate.parse(old.optString("nextDate"));
                    }
                    item.put("interval", interval).put("nextDate", next.toString());
                }
                if (interval.isEmpty() || valueOf(endDate).isEmpty()) item.remove("endDate");
                else {
                    LocalDate end = LocalDate.parse(valueOf(endDate));
                    if (end.isBefore(day)) throw new IllegalArgumentException("Invalid end date");
                    item.put("endDate", end.toString());
                }
                data.putTransaction(item);
                data.processRecurring(LocalDate.now());
            });
            if (saved) dialog.dismiss();
        });
    }

    private String[] categoriesFor(String type) {
        List<String> categories = new ArrayList<>();
        for (JSONObject category : FinanceData.objects(data.categories())) {
            if (type.equals(category.optString("type"))) categories.add(category.optString("name"));
        }
        if (categories.isEmpty()) categories.add("Без категории");
        return categories.toArray(new String[0]);
    }

    private static int walletIndex(List<JSONObject> wallets, String id) {
        for (int i = 0; i < wallets.size(); i++) if (id.equals(wallets.get(i).optString("id"))) return i;
        return 0;
    }

    void wallet(JSONObject previous) {
        JSONObject old = previous == null ? new JSONObject() : previous;
        LinearLayout form = form();
        EditText name = input(form, "Название", old.optString("name"), TEXT);
        Spinner type = select(form, "Тип кошелька", FinanceData.WALLET_TYPES,
                FinanceData.valueIndex(FinanceData.WALLET_KEYS, old.optString("type"), 1));
        EditText balance = input(form, "Баланс", old.optString("balance", "0"), MONEY);
        EditText limit = input(form, "Лимит расходов", old.optString("limit", ""), MONEY);
        EditText goal = input(form, "Сумма цели", old.optString("goalAmount"), MONEY);
        EditText goalDate = date(form, "Срок цели (необязательно)", old.optString("goalDate"));
        AlertDialog dialog = editor(previous == null ? "Новый кошелёк" : "Кошелёк", form);
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            boolean saved = activity.change(() -> {
                if (valueOf(name).isEmpty()) throw new IllegalArgumentException("Missing name");
                JSONObject next = new JSONObject(old.toString()).put("id", old.optString("id", FinanceData.id()))
                        .put("name", valueOf(name)).put("type", FinanceData.WALLET_KEYS[type.getSelectedItemPosition()])
                        .put("balance", value(balance)).put("limit", optionalValue(limit));
                if (valueOf(goal).isEmpty()) next.remove("goalAmount");
                else next.put("goalAmount", value(goal));
                if (valueOf(goalDate).isEmpty()) next.remove("goalDate");
                else next.put("goalDate", LocalDate.parse(valueOf(goalDate)).toString());
                data.saveWallet(next);
            });
            if (saved) dialog.dismiss();
        });
    }

    void budget() {
        LinearLayout form = form();
        Spinner category = select(form, "Категория расходов", categoriesFor("expense"), 0);
        EditText limit = input(form, "Месячный лимит", "", MONEY);
        category.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                limit.setText(data.budgets().optString(selected(category)));
            }
            @Override public void onNothingSelected(AdapterView<?> parent) {}
        });
        showEditor("Бюджет категории", form, () -> data.update(state -> {
            double cap = optionalValue(limit);
            JSONObject budgets = state.getJSONObject("budgets");
            if (cap > 0) budgets.put(selected(category), cap);
            else budgets.remove(selected(category));
        }));
    }

    void categories() {
        LinearLayout form = form();
        activity.addText(form, "Добавить категорию", 17, FinanceActivity.INK, true, 0);
        Spinner type = select(form, "Тип", new String[]{"Расход", "Доход"}, 0);
        EditText name = input(form, "Название категории", "", TEXT);
        activity.addText(form, "Существующие категории", 15, FinanceActivity.MUTED, true, 10);
        for (JSONObject item : FinanceData.objects(data.categories())) {
            activity.addText(form, item.optString("name"), 14, FinanceActivity.INK, false, 5);
        }
        showEditor("Категории", form, () -> {
            if (valueOf(name).isEmpty()) throw new IllegalArgumentException("Missing name");
            String transactionType = FinanceData.TYPES[type.getSelectedItemPosition()];
            for (String existing : categoriesFor(transactionType)) {
                if (existing.equalsIgnoreCase(valueOf(name))) throw new IllegalArgumentException("Duplicate category");
            }
            data.update(state -> state.getJSONArray("categories").put(new JSONObject()
                    .put("name", valueOf(name)).put("type", transactionType).put("subcategories", new JSONArray())));
        });
    }

    void schedules() {
        List<JSONObject> scheduled = new ArrayList<>();
        for (JSONObject item : activity.sortedTransactions()) if (!item.optString("interval").isEmpty()) scheduled.add(item);
        String[] labels = scheduled.stream().map(item -> {
            int interval = FinanceData.valueIndex(FinanceData.INTERVALS, item.optString("interval"), 0);
            return item.optString("category") + " · " + FinanceData.INTERVAL_LABELS[interval]
                    + " · " + item.optString("nextDate");
        }).toArray(String[]::new);
        AlertDialog.Builder dialog = new AlertDialog.Builder(activity).setTitle("Регулярные операции")
                .setPositiveButton("Добавить", (d, which) -> transaction(null)).setNegativeButton("Закрыть", null);
        if (labels.length == 0) dialog.setMessage("Задайте периодичность при добавлении операции.");
        else dialog.setItems(labels, (d, which) -> transaction(scheduled.get(which)));
        dialog.show();
    }

    void currency() {
        new AlertDialog.Builder(activity).setTitle("Валюта учёта")
                .setSingleChoiceItems(FinanceData.CURRENCIES, FinanceData.valueIndex(FinanceData.CURRENCIES, data.currency(), 0), (dialog, selection) -> {
                    String currency = FinanceData.CURRENCIES[selection];
                    dialog.dismiss();
                    if (!currency.equals(data.currency())) activity.change(() -> data.setCurrency(currency));
                }).show();
    }

    void convert() {
        LinearLayout form = form();
        EditText amount = input(form, "Сумма", "100", MONEY);
        Spinner from = select(form, "Из валюты", FinanceData.CURRENCIES, 1);
        Spinner to = select(form, "В валюту", FinanceData.CURRENCIES, 0);
        android.widget.TextView result = activity.text("", 18, FinanceActivity.INK, true);
        form.addView(activity.action("Пересчитать", true, () -> {
            try {
                result.setText(FinanceActivity.format(FinanceData.convert(value(amount), selected(from), selected(to)), selected(to)));
            } catch (Exception invalid) { amount.setError("Введите сумму"); }
        }));
        form.addView(result);
        activity.addText(form, "Справочный курс для расчёта без интернета", 13, FinanceActivity.MUTED, false, 10);
        new AlertDialog.Builder(activity).setTitle("Конвертер валют").setView(scroll(form)).setNegativeButton("Закрыть", null).show();
    }

    void pin() {
        LinearLayout form = form();
        EditText old = data.pin().isEmpty() ? null : pinField(form, "Текущий PIN-код");
        EditText pin = pinField(form, "Новый PIN-код");
        EditText confirmation = pinField(form, "Повторите PIN-код");
        showEditor("Защита приложения", form, () -> {
            if (!valueOf(pin).matches("[0-9]{4}") || !valueOf(pin).equals(valueOf(confirmation))
                    || (old != null && !data.pin().equals(valueOf(old)))) throw new IllegalArgumentException("PIN did not match");
            data.update(payload -> payload.put("pin", valueOf(pin)).put("deviceLock", false));
        });
    }

    void removePin() {
        LinearLayout form = form();
        EditText pin = pinField(form, "Текущий PIN-код");
        showEditor("Отключить PIN-код", form, () -> {
            if (!data.pin().equals(valueOf(pin))) throw new IllegalArgumentException("PIN did not match");
            data.update(payload -> payload.put("pin", ""));
        });
    }

    private EditText pinField(LinearLayout form, String label) {
        EditText input = input(form, label, "", PIN);
        input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(4)});
        return input;
    }

    void importCsv(String content) {
        List<JSONObject> wallets = FinanceData.objects(data.wallets());
        String[] names = wallets.stream().map(wallet -> wallet.optString("name")).toArray(String[]::new);
        LinearLayout form = form();
        Spinner wallet = select(form, "Кошелёк для импорта", names, 0);
        List<JSONObject> entries;
        try {
            entries = FinanceFiles.parseCsv(content, data.currency());
        } catch (Exception invalid) {
            activity.toast("В CSV не найдены колонки даты и суммы или есть неверные значения");
            return;
        }
        if (entries.isEmpty()) { activity.toast("В файле нет операций"); return; }
        activity.addText(form, "Операций к импорту: " + entries.size(), 15, FinanceActivity.INK, false, 8);
        showEditor("Импорт CSV", form, () -> data.importTransactions(entries, wallets.get(wallet.getSelectedItemPosition()).optString("id")));
    }

    private AlertDialog editor(String title, LinearLayout form) {
        return new AlertDialog.Builder(activity).setTitle(title).setView(scroll(form))
                .setPositiveButton("Сохранить", null).setNegativeButton("Отмена", null).create();
    }

    private void showEditor(String title, LinearLayout form, FinanceActivity.Change change) {
        AlertDialog dialog = editor(title, form);
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            if (activity.change(change)) dialog.dismiss();
        });
    }

    private LinearLayout form() {
        LinearLayout form = activity.column();
        form.setPadding(activity.dp(22), activity.dp(8), activity.dp(22), activity.dp(12));
        return form;
    }

    private ScrollView scroll(LinearLayout form) {
        ScrollView scroll = new ScrollView(activity);
        scroll.addView(form);
        return scroll;
    }

    private EditText input(LinearLayout parent, String label, String initial, int inputType) {
        activity.addText(parent, label, 13, FinanceActivity.MUTED, true, 8);
        EditText input = activity.field(label, initial, inputType);
        parent.addView(input);
        return input;
    }

    private EditText date(LinearLayout parent, String label, String initial) {
        EditText date = input(parent, label, initial, InputType.TYPE_NULL);
        date.setShowSoftInputOnFocus(false);
        date.setOnClickListener(v -> {
            LocalDate initialDate = valueOf(date).isEmpty() ? LocalDate.now() : LocalDate.parse(valueOf(date));
            new DatePickerDialog(activity, (picker, year, month, day) -> date.setText(LocalDate.of(year, month + 1, day).toString()),
                    initialDate.getYear(), initialDate.getMonthValue() - 1, initialDate.getDayOfMonth()).show();
        });
        return date;
    }

    private Spinner select(LinearLayout parent, String label, String[] choices, int selected) {
        activity.addText(parent, label, 13, FinanceActivity.MUTED, true, 8);
        Spinner spinner = new Spinner(activity);
        spinner.setContentDescription(label);
        spinner.setMinimumHeight(activity.dp(48));
        setOptions(spinner, choices, selected);
        parent.addView(spinner);
        return spinner;
    }

    private void setOptions(Spinner spinner, String[] choices, int selected) {
        ArrayAdapter<String> adapter = new ArrayAdapter<>(activity, android.R.layout.simple_spinner_item, choices);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinner.setAdapter(adapter);
        if (choices.length > 0) spinner.setSelection(selected);
    }

    private static String selected(Spinner spinner) { return String.valueOf(spinner.getSelectedItem()); }
    private static String valueOf(EditText edit) { return edit.getText().toString().trim(); }
    private static double value(EditText edit) {
        double value = Double.parseDouble(valueOf(edit).replace(',', '.'));
        if (!Double.isFinite(value)) throw new IllegalArgumentException("Invalid amount");
        return value;
    }

    private static double optionalValue(EditText edit) { return valueOf(edit).isEmpty() ? 0 : value(edit); }
    private static String stringAmount(JSONObject item, String original, String base) {
        double number = item.optDouble(original, item.optDouble(base, Double.NaN));
        return Double.isNaN(number) ? "" : Double.toString(Math.abs(number));
    }
}
