package com.davidbugayov.financeanalyzer;

import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;

final class LegacySnapshot {
    private LegacySnapshot() {}

    private static String localDate(long timestamp) {
        return Instant.ofEpochMilli(timestamp).atZone(ZoneId.systemDefault()).toLocalDate().toString();
    }

    static JSONObject read(Context context) throws JSONException {
        File databaseFile = context.getDatabasePath("finance_analyzer.db");
        SharedPreferences settings = preferences(context, "finance_analyzer_prefs");
        SharedPreferences wallets = preferences(context, "wallet_prefs");
        SharedPreferences categories = preferences(context, "category_preferences");
        SharedPreferences sources = preferences(context, "source_preferences");

        JSONObject snapshot = new JSONObject();
        snapshot.put("hasLegacyData", databaseFile.exists() || !settings.getAll().isEmpty()
                || !wallets.getAll().isEmpty() || !categories.getAll().isEmpty() || !sources.getAll().isEmpty());
        snapshot.put("wallets", array(wallets, "wallets"));
        snapshot.put("incomeCategories", array(categories, "income_categories"));
        snapshot.put("expenseCategories", array(categories, "expense_categories"));
        snapshot.put("deletedIncomeCategories", array(categories, "deleted_default_income_categories"));
        snapshot.put("deletedExpenseCategories", array(categories, "deleted_default_expense_categories"));
        snapshot.put("sources", array(sources, "custom_sources"));
        snapshot.put("deletedSources", array(sources, "deleted_default_sources"));
        snapshot.put("currency", settings.getString("currency", null));
        snapshot.put("language", settings.getString("app_language", null));
        snapshot.put("deviceLock", settings.getBoolean("biometric_enabled", false)
                && !settings.getBoolean("app_lock_enabled", false));
        if (settings.getBoolean("app_lock_enabled", false)) {
            String pin = settings.getString("pin_code", null);
            if (pin == null || !pin.matches("[0-9]{4}")) {
                throw new IllegalStateException("Legacy app lock needs a supported PIN");
            }
            snapshot.put("pin", pin);
        }

        SharedPreferences achievements = preferences(context, "achievements");
        JSONArray progress = new JSONArray();
        for (String key : achievements.getAll().keySet()) {
            if (!key.endsWith("_progress")) continue;
            String id = key.substring(0, key.length() - "_progress".length());
            long date = achievements.getLong(id + "_date", 0);
            progress.put(new JSONObject().put("id", id).put("progress", achievements.getInt(key, 0))
                    .put("unlocked", achievements.getBoolean(id + "_unlocked", false))
                    .put("date", date > 0 ? localDate(date) : null));
        }
        snapshot.put("achievements", progress);
        JSONArray transactions = new JSONArray();
        JSONArray subcategories = new JSONArray();
        if (databaseFile.exists()) {
            try (SQLiteDatabase database = SQLiteDatabase.openDatabase(
                    databaseFile.getPath(), null, SQLiteDatabase.OPEN_READONLY)) {
                if (database.getVersion() != 20) {
                    throw new IllegalStateException("Unsupported legacy database schema");
                }
                try (Cursor rows = database.rawQuery("SELECT * FROM subcategories", null)) {
                    while (rows.moveToNext()) {
                        subcategories.put(new JSONObject()
                                .put("id", rows.getLong(rows.getColumnIndexOrThrow("id")))
                                .put("name", string(rows, "name"))
                                .put("categoryId", string(rows, "category_id")));
                    }
                }
                try (Cursor rows = database.rawQuery("SELECT * FROM transactions ORDER BY date DESC, id DESC", null)) {
                    while (rows.moveToNext()) {
                        long timestamp = rows.getLong(rows.getColumnIndexOrThrow("date"));
                        int subcategoryColumn = rows.getColumnIndexOrThrow("subcategory_id");
                        transactions.put(new JSONObject()
                                .put("id", string(rows, "id_string"))
                                .put("amount", string(rows, "amount"))
                                .put("category", string(rows, "category"))
                                .put("categoryId", string(rows, "categoryId"))
                                .put("isExpense", rows.getInt(rows.getColumnIndexOrThrow("isExpense")) != 0)
                                .put("isTransfer", rows.getInt(rows.getColumnIndexOrThrow("isTransfer")) != 0)
                                .put("timestamp", timestamp)
                                .put("date", localDate(timestamp))
                                .put("note", string(rows, "note"))
                                .put("title", string(rows, "title"))
                                .put("source", string(rows, "source"))
                                .put("sourceColor", rows.getInt(rows.getColumnIndexOrThrow("sourceColor")))
                                .put("walletIds", string(rows, "wallet_ids"))
                                .put("subcategoryId", rows.isNull(subcategoryColumn)
                                        ? JSONObject.NULL : rows.getLong(subcategoryColumn)));
                    }
                }
            }
        }
        return snapshot.put("transactions", transactions).put("subcategories", subcategories);
    }

    static JSONObject migrate(JSONObject snapshot) throws JSONException {
        String currency = snapshot.optString("currency", "RUB");
        JSONArray wallets = new JSONArray();
        JSONArray transactions = new JSONArray();
        JSONArray categories = new JSONArray();
        addCategories(categories, snapshot, true);
        addCategories(categories, snapshot, false);
        for (JSONObject entry : FinanceData.objects(snapshot.getJSONArray("wallets"))) {
            String type = entry.optString("type", "other").toLowerCase(Locale.ROOT);
            JSONObject wallet = new JSONObject()
                    .put("id", entry.getString("id")).put("name", entry.getString("name")).put("type", type)
                    .put("color", entry.optInt("color", 0))
                    .put("balance", money(entry.optJSONObject("balance"), currency))
                    .put("limit", money(entry.optJSONObject("limit"), currency))
                    .put("spent", money(entry.optJSONObject("spent"), currency))
                    .put("parentWalletId", entry.opt("parentWalletId"))
                    .put("legacyBudget", entry);
            if (entry.has("goalAmount")) wallet.put("goalAmount", money(entry.optJSONObject("goalAmount"), currency));
            if (entry.optLong("goalDate") > 0) wallet.put("goalDate", localDate(entry.getLong("goalDate")));
            wallets.put(wallet);
        }
        for (JSONObject source : FinanceData.objects(snapshot.getJSONArray("sources"))) {
            String name = source.getString("name");
            if (!contains(snapshot.getJSONArray("deletedSources"), name)) sourceWallet(wallets, name, "");
        }
        for (JSONObject entry : FinanceData.objects(snapshot.getJSONArray("transactions"))) {
            String[] parts = entry.getString("amount").split(",", -1);
            double original = Double.parseDouble(parts[0]);
            String originalCurrency = parts.length > 1 ? parts[1] : "RUB";
            boolean expense = entry.getBoolean("isExpense");
            boolean transfer = entry.getBoolean("isTransfer");
            String categoryName = entry.optString("category", "");
            if (categoryName.isEmpty()) categoryName = "Без категории";
            JSONObject category = transfer ? null : category(categories, categoryName, expense);
            List<String> ids = new ArrayList<>(new LinkedHashSet<>(java.util.Arrays.asList(entry.optString("walletIds").split(","))));
            ids.removeIf(String::isEmpty);
            String walletId = ids.stream().filter(id -> FinanceData.find(wallets, id) != null).findFirst().orElse("");
            boolean hasWalletBalance = FinanceData.find(wallets, walletId) != null;
            if (!hasWalletBalance) {
                walletId = sourceWallet(wallets, entry.optString("source", "Без источника"), ids.isEmpty() ? "" : ids.get(0));
            }
            String target = "";
            if (transfer) {
                for (String id : ids) {
                    if (!id.equals(walletId) && FinanceData.find(wallets, id) != null) {
                        target = id;
                        break;
                    }
                }
            }
            String subcategory = "";
            for (JSONObject child : FinanceData.objects(snapshot.getJSONArray("subcategories"))) {
                if (entry.optLong("subcategoryId", -1) == child.optLong("id")) subcategory = child.getString("name");
            }
            if (category != null && !subcategory.isEmpty() && !contains(category.getJSONArray("subcategories"), subcategory)) {
                category.getJSONArray("subcategories").put(subcategory);
            }
            transactions.put(new JSONObject()
                    .put("id", entry.getString("id")).put("date", entry.getString("date"))
                    .put("type", transfer ? "transfer" : expense ? "expense" : "income")
                    .put("amount", FinanceData.convert(Math.abs(original), originalCurrency, currency))
                    .put("originalAmount", original).put("originalCurrency", originalCurrency)
                    .put("category", categoryName).put("subcategory", subcategory)
                    .put("walletId", walletId).put("targetWalletId", target)
                    .put("historicalWithoutBalance", !hasWalletBalance)
                    .put("title", entry.optString("title")).put("note", entry.optString("note"))
                    .put("legacy", entry));
        }
        if (wallets.length() == 0) wallets.put(new JSONObject().put("id", "cash").put("name", "Наличные")
                .put("type", "cash").put("balance", 0).put("limit", 0));
        return new JSONObject().put("schema", 1).put("currency", currency)
                .put("pin", snapshot.optString("pin")).put("language", snapshot.optString("language", "ru"))
                .put("deviceLock", snapshot.optBoolean("deviceLock"))
                .put("legacyMigrated", snapshot.optBoolean("hasLegacyData"))
                .put("categories", categories).put("wallets", wallets).put("transactions", transactions)
                .put("legacyAchievements", snapshot.getJSONArray("achievements")).put("budgets", new JSONObject());
    }

    private static void addCategories(JSONArray categories, JSONObject snapshot, boolean expense) throws JSONException {
        String[] defaults = expense ? FinanceData.EXPENSE_CATEGORIES : FinanceData.INCOME_CATEGORIES;
        JSONArray deleted = snapshot.getJSONArray(expense ? "deletedExpenseCategories" : "deletedIncomeCategories");
        for (String name : defaults) if (!contains(deleted, name)) category(categories, name, expense);
        for (JSONObject item : FinanceData.objects(snapshot.getJSONArray(expense ? "expenseCategories" : "incomeCategories"))) {
            JSONObject category = category(categories, item.getString("name"), expense);
            category.put("legacy", item);
        }
    }

    private static JSONObject category(JSONArray categories, String name, boolean expense) throws JSONException {
        String type = expense ? "expense" : "income";
        for (JSONObject existing : FinanceData.objects(categories)) {
            if (type.equals(existing.optString("type")) && name.equals(existing.optString("name"))) return existing;
        }
        JSONObject category = new JSONObject().put("name", name).put("type", type).put("subcategories", new JSONArray());
        categories.put(category);
        return category;
    }

    private static boolean contains(JSONArray array, String name) {
        for (int i = 0; i < array.length(); i++) if (name.equals(array.optString(i))) return true;
        return false;
    }

    private static String sourceWallet(JSONArray wallets, String name, String id) throws JSONException {
        for (JSONObject existing : FinanceData.objects(wallets)) {
            if (id.isEmpty() ? name.equals(existing.optString("name")) : id.equals(existing.optString("id"))) {
                return existing.getString("id");
            }
        }
        String newId = id.isEmpty() ? "legacy-source:" + name : id;
        wallets.put(new JSONObject().put("id", newId).put("name", name.isEmpty() ? "Без источника" : name)
                .put("type", "other").put("balance", 0).put("limit", 0));
        return newId;
    }

    private static double money(JSONObject value, String currency) throws JSONException {
        if (value == null) return 0;
        return FinanceData.convert(value.getDouble("amount"), value.optString("currency", currency), currency);
    }

    private static SharedPreferences preferences(Context context, String name) {
        return context.getSharedPreferences(name, Context.MODE_PRIVATE);
    }

    private static JSONArray array(SharedPreferences preferences, String key) throws JSONException {
        return new JSONArray(preferences.getString(key, "[]"));
    }

    private static String string(Cursor cursor, String name) {
        return cursor.getString(cursor.getColumnIndexOrThrow(name));
    }
}
