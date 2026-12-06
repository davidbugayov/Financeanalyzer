package com.davidbugayov.financeanalyzer;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

final class FinanceFiles {
    private FinanceFiles() {}

    static String read(InputStream input) throws IOException {
        ByteArrayOutputStream content = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int count;
        while ((count = input.read(buffer)) != -1) content.write(buffer, 0, count);
        return new String(content.toByteArray(), StandardCharsets.UTF_8).replaceFirst("^\uFEFF", "");
    }

    static String csv(FinanceData data) {
        StringBuilder text = new StringBuilder("\uFEFFДата;Сумма;Валюта;Тип;Категория;Название;Заметка;Кошелёк;Получатель\r\n");
        for (JSONObject item : FinanceData.objects(data.transactions())) {
            for (String value : new String[]{item.optString("date"),
                    item.optString("originalAmount", item.optString("amount")),
                    item.optString("originalCurrency", data.currency()), item.optString("type"), item.optString("category"),
                    item.optString("title"), item.optString("note"), walletName(data, item.optString("walletId")),
                    walletName(data, item.optString("targetWalletId"))}) {
                text.append('"').append(value.replace("\"", "\"\"")).append('"').append(';');
            }
            text.setLength(text.length() - 1);
            text.append("\r\n");
        }
        return text.toString();
    }

    private static String walletName(FinanceData data, String id) {
        JSONObject wallet = FinanceData.find(data.wallets(), id);
        return wallet == null ? "" : wallet.optString("name");
    }

    static List<JSONObject> parseCsv(String text, String base) throws Exception {
        String first = text.split("\\R", 2)[0];
        char separator = first.indexOf(';') >= 0 ? ';' : first.indexOf('\t') >= 0 ? '\t' : ',';
        List<List<String>> rows = parse(text, separator);
        if (rows.isEmpty()) throw new IOException("Empty CSV");
        List<String> headings = rows.remove(0);
        int date = column(headings, "date", "дата", "дата операции", "дата платежа", "дата и время операции");
        int sum = column(headings, "amount", "сумма", "сумма операции", "сумма платежа", "сумма в валюте операции");
        if (date < 0 || sum < 0) throw new IOException("Missing required columns");
        int type = column(headings, "type", "тип", "тип операции");
        int category = column(headings, "category", "категория");
        int note = column(headings, "note", "заметка", "описание", "назначение платежа");
        int title = column(headings, "title", "название");
        int currency = column(headings, "currency", "валюта", "валюта операции");
        int target = column(headings, "target", "получатель");
        List<JSONObject> operations = new ArrayList<>();
        for (List<String> row : rows) {
            if (row.stream().allMatch(String::isEmpty)) continue;
            String rawDate = cell(row, date);
            LocalDate day = rawDate.matches("^\\d{4}-\\d{2}-\\d{2}.*") ? LocalDate.parse(rawDate.substring(0, 10))
                    : LocalDate.parse(rawDate.split(" ")[0], DateTimeFormatter.ofPattern("d.M.uuuu"));
            double raw = Double.parseDouble(cell(row, sum).replaceAll("[\\s\u00a0\u202f]", "").replace(',', '.'));
            if (!Double.isFinite(raw) || raw == 0) continue;
            String direction = cell(row, type).toLowerCase(Locale.ROOT);
            boolean transfer = Arrays.asList("transfer", "перевод").contains(direction);
            boolean expense = Arrays.asList("expense", "расход", "списание").contains(direction)
                    || (!Arrays.asList("income", "доход", "пополнение").contains(direction) && raw < 0);
            String currencyCode = cell(row, currency).toUpperCase(Locale.ROOT);
            if (currencyCode.isEmpty()) currencyCode = base;
            if (!Arrays.asList(FinanceData.CURRENCIES).contains(currencyCode)) throw new IOException("Unsupported currency");
            operations.add(new JSONObject().put("id", FinanceData.id()).put("date", day.toString())
                    .put("originalAmount", Math.abs(raw)).put("originalCurrency", currencyCode)
                    .put("amount", FinanceData.convert(Math.abs(raw), currencyCode, base))
                    .put("type", transfer ? "transfer" : expense ? "expense" : "income")
                    .put("category", cell(row, category).isEmpty() ? "Без категории" : cell(row, category))
                    .put("note", cell(row, note)).put("title", cell(row, title)).put("targetName", cell(row, target)));
        }
        return operations;
    }

    private static int column(List<String> labels, String... names) {
        for (int i = 0; i < labels.size(); i++) {
            String caption = labels.get(i).trim().toLowerCase(Locale.ROOT);
            if (Arrays.asList(names).contains(caption)) return i;
        }
        return -1;
    }

    private static String cell(List<String> row, int index) { return index >= 0 && index < row.size() ? row.get(index).trim() : ""; }

    private static List<List<String>> parse(String text, char delimiter) throws IOException {
        List<List<String>> rows = new ArrayList<>();
        List<String> row = new ArrayList<>();
        StringBuilder field = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (ch == '"') {
                if (quoted && i + 1 < text.length() && text.charAt(i + 1) == '"') { field.append('"'); i++; }
                else quoted = !quoted;
            } else if (!quoted && (ch == delimiter || ch == '\n' || ch == '\r')) {
                row.add(field.toString());
                field.setLength(0);
                if (ch != delimiter) {
                    if (ch == '\r' && i + 1 < text.length() && text.charAt(i + 1) == '\n') i++;
                    rows.add(row);
                    row = new ArrayList<>();
                }
            } else field.append(ch);
        }
        if (quoted) throw new IOException("Unclosed quote");
        if (field.length() > 0 || !row.isEmpty()) {
            row.add(field.toString());
            rows.add(row);
        }
        return rows;
    }
}
