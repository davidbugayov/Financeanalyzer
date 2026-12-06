package com.davidbugayov.financeanalyzer;

import android.content.Context;
import android.util.AtomicFile;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

final class FinanceData {
    static final String[] CURRENCIES = {"RUB", "USD", "EUR", "GBP", "JPY", "CNY", "KZT", "BYN", "UAH", "TRY"};
    private static final double[] PER_USD = {92.5, 1, .92, .79, 150, 7.24, 490, 3.27, 41, 35};
    private static final String[] SYMBOLS = {"₽", "$", "€", "£", "¥", "¥", "₸", "Br", "₴", "₺"};
    static final String[] EXPENSE_CATEGORIES = {"Продукты", "Транспорт", "Кафе и рестораны", "Жилье и ЖКХ", "Здоровье", "Одежда и обувь", "Развлечения", "Связь и Интернет", "Образование", "Путешествия", "Другие расходы"};
    static final String[] INCOME_CATEGORIES = {"Зарплата", "Подработка", "Инвестиции", "Подарки", "Другие доходы"};
    static final String[] WALLET_TYPES = {"Наличные", "Карта", "Сбережения", "Инвестиции", "Цель", "Другое"};
    static final String[] WALLET_KEYS = {"cash", "card", "savings", "investment", "goal", "other"};
    static final String[] INTERVAL_LABELS = {"Без повтора", "Ежедневно", "Еженедельно", "Раз в 2 недели", "Ежемесячно", "Ежегодно"};
    static final String[] INTERVALS = {"", "daily", "weekly", "biweekly", "monthly", "yearly"};
    static final String[] TYPE_LABELS = {"Расход", "Доход", "Перевод"};
    static final String[] TYPES = {"expense", "income", "transfer"};

    private final AtomicFile file;
    private JSONObject payload;

    FinanceData(Context context) throws IOException, JSONException {
        file = new AtomicFile(new File(context.getFilesDir(), "finance-v61.json"));
        if (file.getBaseFile().exists() || new File(file.getBaseFile().getPath() + ".bak").exists()) {
            payload = new JSONObject(new String(file.readFully(), StandardCharsets.UTF_8));
        } else {
            payload = LegacySnapshot.migrate(LegacySnapshot.read(context));
            persist(payload);
        }
        validate(payload);
    }

    JSONArray transactions() { return payload.optJSONArray("transactions"); }
    JSONArray wallets() { return payload.optJSONArray("wallets"); }
    JSONArray categories() { return payload.optJSONArray("categories"); }
    JSONObject budgets() { return payload.optJSONObject("budgets"); }
    String currency() { return payload.optString("currency", "RUB"); }
    String pin() { return payload.optString("pin", ""); }
    boolean usesDeviceLock() { return payload.optBoolean("deviceLock"); }
    boolean balanceHidden() { return payload.optBoolean("balanceHidden"); }
    JSONObject backup() throws JSONException {
        JSONObject backup = new JSONObject(payload.toString());
        backup.remove("pin");
        backup.remove("deviceLock");
        return backup;
    }

    void restore(JSONObject backup) throws IOException, JSONException {
        validate(backup);
        backup.put("pin", pin());
        backup.put("deviceLock", usesDeviceLock());
        persist(backup);
        payload = backup;
    }

    interface Change { void apply(JSONObject data) throws JSONException; }

    void update(Change change) throws IOException, JSONException {
        JSONObject next = new JSONObject(payload.toString());
        change.apply(next);
        persist(next);
        payload = next;
    }

    private void persist(JSONObject data) throws IOException {
        FileOutputStream output = file.startWrite();
        try {
            output.write(data.toString().getBytes(StandardCharsets.UTF_8));
            file.finishWrite(output);
        } catch (IOException failure) {
            file.failWrite(output);
            throw failure;
        }
    }

    private static void validate(JSONObject data) throws JSONException {
        if (data.getInt("schema") != 1) throw new JSONException("Unsupported backup format");
        for (JSONObject entry : objects(data.getJSONArray("transactions"))) {
            entry.getString("id");
            entry.getDouble("amount");
            LocalDate.parse(entry.getString("date"));
            if (!Arrays.asList(TYPES).contains(entry.getString("type"))) throw new JSONException("Invalid transaction type");
        }
        for (JSONObject wallet : objects(data.getJSONArray("wallets"))) {
            wallet.getString("id");
            wallet.getString("name");
            wallet.getDouble("balance");
        }
        for (JSONObject category : objects(data.getJSONArray("categories"))) category.getString("name");
        data.getJSONObject("budgets");
    }

    void putTransaction(JSONObject transaction) throws IOException, JSONException {
        update(data -> {
            JSONArray entries = data.getJSONArray("transactions");
            int existing = indexOf(entries, transaction.getString("id"));
            if (existing >= 0) adjustBalances(data.getJSONArray("wallets"), entries.getJSONObject(existing), -1);
            adjustBalances(data.getJSONArray("wallets"), transaction, 1);
            if (existing < 0) entries.put(transaction);
            else entries.put(existing, transaction);
        });
    }

    void deleteTransaction(String id) throws IOException, JSONException {
        update(data -> {
            JSONArray entries = data.getJSONArray("transactions");
            int index = indexOf(entries, id);
            if (index >= 0) {
                adjustBalances(data.getJSONArray("wallets"), entries.getJSONObject(index), -1);
                entries.remove(index);
            }
        });
    }

    private static void adjustBalances(JSONArray wallets, JSONObject transaction, int direction) throws JSONException {
        if (transaction.optBoolean("historicalWithoutBalance")) return;
        double amount = transaction.getDouble("amount") * direction;
        boolean income = "income".equals(transaction.getString("type"));
        alterBalance(wallets, transaction.optString("walletId"), income ? amount : -amount);
        alterBalance(wallets, transaction.optString("targetWalletId"), amount);
    }

    private static void alterBalance(JSONArray wallets, String id, double delta) throws JSONException {
        JSONObject wallet = find(wallets, id);
        if (wallet != null) wallet.put("balance", wallet.optDouble("balance", 0) + delta);
    }

    void saveWallet(JSONObject wallet) throws IOException, JSONException {
        update(data -> {
            JSONArray list = data.getJSONArray("wallets");
            int index = indexOf(list, wallet.getString("id"));
            if (index < 0) list.put(wallet);
            else list.put(index, wallet);
        });
    }

    void importTransactions(List<JSONObject> operations, String walletId) throws IOException, JSONException {
        update(data -> {
            JSONArray entries = data.getJSONArray("transactions");
            JSONArray wallets = data.getJSONArray("wallets");
            for (JSONObject item : operations) {
                item.put("walletId", walletId);
                String target = item.optString("targetName");
                item.remove("targetName");
                if ("transfer".equals(item.optString("type"))) {
                    for (JSONObject wallet : objects(wallets)) {
                        if (target.equals(wallet.optString("name")) && !walletId.equals(wallet.optString("id"))) {
                            item.put("targetWalletId", wallet.optString("id"));
                            break;
                        }
                    }
                    if (!item.has("targetWalletId")) item.put("historicalWithoutBalance", true);
                }
                adjustBalances(wallets, item, 1);
                entries.put(item);
            }
        });
    }

    void setCurrency(String code) throws JSONException, IOException {
        update(data -> {
            String previous = data.getString("currency");
            for (JSONObject entry : objects(data.getJSONArray("transactions"))) {
                double original = entry.optDouble("originalAmount", entry.optDouble("amount", 0));
                String originalCode = entry.optString("originalCurrency", previous);
                entry.put("amount", convert(original, originalCode, code));
                entry.put("originalAmount", original).put("originalCurrency", originalCode);
            }
            for (JSONObject wallet : objects(data.getJSONArray("wallets"))) {
                for (String key : new String[]{"balance", "limit", "spent", "goalAmount"}) {
                    if (wallet.has(key)) wallet.put(key, convert(wallet.optDouble(key, 0), previous, code));
                }
            }
            JSONObject budgets = data.getJSONObject("budgets");
            java.util.Iterator<String> keys = budgets.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                budgets.put(key, convert(budgets.getDouble(key), previous, code));
            }
            data.put("currency", code);
        });
    }

    static LocalDate nextDate(LocalDate date, String interval) {
        switch (interval) {
            case "daily": return date.plusDays(1);
            case "weekly": return date.plusWeeks(1);
            case "biweekly": return date.plusWeeks(2);
            case "monthly": return date.plusMonths(1);
            case "yearly": return date.plusYears(1);
            default: throw new IllegalArgumentException("Unknown frequency");
        }
    }

    void processRecurring(LocalDate today) throws JSONException, IOException {
        if (objects(transactions()).stream().noneMatch(entry -> due(entry, today))) return;
        update(data -> {
            JSONArray entries = data.getJSONArray("transactions");
            JSONArray wallets = data.getJSONArray("wallets");
            for (JSONObject template : objects(entries)) {
                String interval = template.optString("interval");
                if (!due(template, today)) continue;
                LocalDate next = LocalDate.parse(template.getString("nextDate"));
                LocalDate last = template.has("endDate") ? LocalDate.parse(template.getString("endDate")) : today;
                while (!next.isAfter(today) && !next.isAfter(last)) {
                    JSONObject item = new JSONObject(template.toString());
                    String id = template.getString("id") + "@" + next;
                    if (indexOf(entries, id) < 0) {
                        item.put("id", id).put("date", next.toString());
                        item.remove("interval");
                        item.remove("nextDate");
                        item.remove("endDate");
                        item.remove("historicalWithoutBalance");
                        entries.put(item);
                        adjustBalances(wallets, item, 1);
                    }
                    next = nextDate(next, interval);
                }
                template.put("nextDate", next.toString());
            }
        });
    }

    private static boolean due(JSONObject entry, LocalDate today) {
        String next = entry.optString("nextDate");
        String end = entry.optString("endDate");
        return !entry.optString("interval").isEmpty() && !next.isEmpty() && next.compareTo(today.toString()) <= 0
                && (end.isEmpty() || next.compareTo(end) <= 0);
    }

    double total(String type, YearMonth month) {
        double total = 0;
        for (JSONObject item : objects(transactions())) {
            if (type.equals(item.optString("type")) && (month == null || item.optString("date").startsWith(month.toString()))) {
                total += item.optDouble("amount", 0);
            }
        }
        return total;
    }

    Map<String, Double> expenses(YearMonth month) {
        Map<String, Double> byCategory = new LinkedHashMap<>();
        for (JSONObject item : objects(transactions())) {
            if ("expense".equals(item.optString("type")) && item.optString("date").startsWith(month.toString())) {
                String category = item.optString("category", "Без категории");
                byCategory.merge(category, item.optDouble("amount", 0), Double::sum);
            }
        }
        return byCategory;
    }

    int healthScore(YearMonth month) {
        double income = total("income", month);
        double expenses = total("expense", month);
        int entries = 0;
        for (JSONObject item : objects(transactions())) {
            if (item.optString("date").startsWith(month.toString()) && !"transfer".equals(item.optString("type"))) entries++;
        }
        if (entries == 0) return -1;
        double limit = 0;
        boolean reserves = false;
        for (JSONObject wallet : objects(wallets())) {
            limit += wallet.optDouble("limit", 0);
            String type = wallet.optString("type");
            reserves |= ("savings".equals(type) || "investment".equals(type) || "goal".equals(type)) && wallet.optDouble("balance", 0) > 0;
        }
        double savingsRate = income > 0 ? Math.max(0, (income - expenses) / income) : 0;
        double savingsScore = Math.min(35, savingsRate * 175);
        double control = limit > 0 ? Math.max(5, 25 - Math.max(0, expenses / limit - 1) * 30) : expenses <= income ? 22 : 10;
        int stability = income > 0 ? entries >= 10 ? 20 : 14 : 8;
        return (int) Math.round(savingsScore + control + stability + (reserves ? 20 : 10));
    }

    double[] projection(YearMonth month) {
        double[] forecast = new double[3];
        List<Double> signals = new ArrayList<>();
        for (int i = 3; i >= 1; i--) {
            double previous = total("expense", month.minusMonths(i));
            if (previous > 0) signals.add(previous);
        }
        LocalDate today = LocalDate.now();
        double current = total("expense", month);
        if (current > 0 && today.getDayOfMonth() >= 5) {
            signals.add(current * month.lengthOfMonth() / today.getDayOfMonth());
        }
        double baseline = 0;
        double trend = 0;
        int count = signals.size();
        if (count > 0) {
            double recent = signals.get(count - 1);
            baseline = recent;
            if (count >= 2) {
                double previous = signals.get(count - 2);
                baseline = count == 2 ? .6 * recent + .4 * previous
                        : .5 * recent + .3 * previous + .2 * signals.get(count - 3);
                trend = Math.max(-.08, Math.min(.12, ((recent - previous) / previous) * .5));
            }
        }
        double budgetTotal = 0;
        java.util.Iterator<String> limits = budgets().keys();
        while (limits.hasNext()) budgetTotal += budgets().optDouble(limits.next(), 0);
        if (baseline > 0 && budgetTotal > 0) baseline = baseline * .8 + budgetTotal * .2;
        for (int i = 0; i < forecast.length; i++) {
            YearMonth target = month.plusMonths(i + 1);
            double season = target.getMonthValue() == 12 ? 1.12 : target.getMonthValue() == 1 ? .95 : 1 + .02 * i;
            double commitments = recurringExpenses(target);
            forecast[i] = Math.max(commitments, baseline * Math.pow(1 + trend, i + 1) * season);
        }
        return forecast;
    }

    private double recurringExpenses(YearMonth month) {
        double total = 0;
        for (JSONObject item : objects(transactions())) {
            String interval = item.optString("interval");
            if (interval.isEmpty() || !"expense".equals(item.optString("type"))) continue;
            LocalDate date = LocalDate.parse(item.optString("nextDate"));
            LocalDate last = item.has("endDate") ? LocalDate.parse(item.optString("endDate")) : month.atEndOfMonth();
            while (!date.isAfter(last) && !date.isAfter(month.atEndOfMonth())) {
                if (YearMonth.from(date).equals(month)) total += item.optDouble("amount", 0);
                date = nextDate(date, interval);
            }
        }
        return total;
    }

    static List<JSONObject> objects(JSONArray array) {
        if (array == null) return Collections.emptyList();
        List<JSONObject> result = new ArrayList<>(array.length());
        for (int i = 0; i < array.length(); i++) {
            JSONObject object = array.optJSONObject(i);
            if (object != null) result.add(object);
        }
        return result;
    }

    static int indexOf(JSONArray list, String id) {
        if (id.isEmpty()) return -1;
        for (int i = 0; i < list.length(); i++) {
            JSONObject item = list.optJSONObject(i);
            if (item != null && id.equals(item.optString("id"))) return i;
        }
        return -1;
    }

    static JSONObject find(JSONArray list, String id) {
        int index = indexOf(list, id);
        return index < 0 ? null : list.optJSONObject(index);
    }

    static int valueIndex(String[] values, String value, int fallback) {
        int index = Arrays.asList(values).indexOf(value);
        return index < 0 ? fallback : index;
    }

    static double convert(double amount, String from, String to) {
        if (from.equals(to)) return amount;
        return amount * PER_USD[valueIndex(CURRENCIES, to, 0)] / PER_USD[valueIndex(CURRENCIES, from, 0)];
    }

    static String symbol(String currency) { return SYMBOLS[valueIndex(CURRENCIES, currency, 0)]; }
    static String id() { return UUID.randomUUID().toString(); }
}
