import { Transaction } from '../types';

export function exportTransactionsToCSV(transactions: Transaction[]): string {
  const headers = ['ID', 'Дата', 'Тип', 'Сумма', 'Категория', 'Подкатегория', 'Кошелек', 'Заметка'];
  const rows = transactions.map((t) => [
    t.id,
    t.date,
    t.type === 'expense' ? 'Расход' : t.type === 'income' ? 'Доход' : 'Перевод',
    t.amount.toString(),
    `"${(t.category || '').replace(/"/g, '""')}"`,
    `"${(t.subcategory || '').replace(/"/g, '""')}"`,
    t.walletId,
    `"${(t.note || '').replace(/"/g, '""')}"`,
  ]);

  return [headers.join(';'), ...rows.map((r) => r.join(';'))].join('\n');
}

function readCsvRows(content: string, delimiter: string): { rows: string[][]; unclosedQuote: boolean } {
  const rows: string[][] = [];
  let row: string[] = [];
  let field = '';
  let quoted = false;
  for (let index = 0; index < content.length; index++) {
    const char = content[index];
    if (quoted) {
      if (char === '"' && content[index + 1] === '"') {
        field += '"';
        index++;
      } else if (char === '"') {
        quoted = false;
      } else {
        field += char;
      }
    } else if (char === '"' && field.trim() === '') {
      quoted = true;
      field = '';
    } else if (char === delimiter || char === '\n' || char === '\r') {
      row.push(field);
      field = '';
      if (char !== delimiter) {
        if (char === '\r' && content[index + 1] === '\n') index++;
        rows.push(row);
        row = [];
      }
    } else {
      field += char;
    }
  }
  if (!quoted && (row.length || field)) rows.push([...row, field]);
  return { rows, unclosedQuote: quoted };
}

export function parseBankStatement(
  content: string,
  bank: 'tinkoff' | 'sberbank' | 'alfabank' | 'generic',
  defaultWalletId: string
): { transactions: Transaction[]; errors: string[] } {
  const firstLine = content.trimStart().split(/\r?\n/, 1)[0];
  const delimiter = firstLine.includes(';') ? ';' : firstLine.includes('\t') ? '\t' : ',';
  const { rows, unclosedQuote } = readCsvRows(content.replace(/^\uFEFF/, ''), delimiter);
  const records = rows.filter((row) => row.some((field) => field.trim() !== ''));
  const result: Transaction[] = [];
  const errors: string[] = unclosedQuote ? ['В CSV не закрыта кавычка'] : [];
  if (records.length < 2) {
    return { transactions: [], errors: errors.length ? errors : ['Файл пуст или содержит только заголовок'] };
  }

  const clean = (value: string | undefined) => (value ?? '').trim();
  for (let i = 1; i < records.length; i++) {
    const cols = records[i];

    if (cols.length < 3) continue;

    try {
      let date = new Date().toISOString().split('T')[0];
      let amount = 0;
      let isExpense = true;
      let category = 'Прочее';
      let note = '';

      if (bank === 'tinkoff') {
        // Tinkoff format: Дата;...;Сумма операции;...;Категория;...;Описание
        // Usually cols: [0] Date, [4] Amount, [9] Category, [11] Description
        const rawDate = clean(cols[0]);
        if (rawDate.includes('.')) {
          const parts = rawDate.split(' ')[0].split('.');
          if (parts.length === 3) date = `${parts[2]}-${parts[1].padStart(2, '0')}-${parts[0].padStart(2, '0')}`;
        }
        const rawAmount = parseFloat((clean(cols[4]) || clean(cols[6]) || '0').replace(',', '.').replace(/\s/g, ''));
        amount = Math.abs(rawAmount);
        isExpense = rawAmount < 0;
        category = clean(cols[9]) || clean(cols[8]) || 'Другие расходы';
        note = clean(cols[11]) || clean(cols[10]) || '';
      } else if (bank === 'sberbank') {
        // Sber format: Дата;Время;...;Описание;Категория;Сумма
        const rawDate = clean(cols[0]);
        if (rawDate.includes('.')) {
          const parts = rawDate.split('.');
          if (parts.length === 3) date = `${parts[2]}-${parts[1].padStart(2, '0')}-${parts[0].padStart(2, '0')}`;
        }
        const rawAmount = parseFloat((clean(cols[cols.length - 2]) || clean(cols[cols.length - 1]) || '0').replace(',', '.').replace(/[^\d.-]/g, ''));
        amount = Math.abs(rawAmount);
        isExpense = rawAmount < 0 || (clean(cols[cols.length - 1]).includes('-'));
        category = clean(cols[4]) || 'Другие расходы';
        note = clean(cols[3]) || '';
      } else if (bank === 'alfabank') {
        // Alfa format: ...;Дата;...;Сумма;...;Назначение
        const rawDate = clean(cols[2]) || clean(cols[1]);
        if (rawDate.includes('.')) {
          const parts = rawDate.split('.');
          if (parts.length === 3) date = `${parts[2]}-${parts[1].padStart(2, '0')}-${parts[0].padStart(2, '0')}`;
        }
        const rawAmount = parseFloat((clean(cols[5]) || clean(cols[3]) || '0').replace(',', '.').replace(/\s/g, ''));
        amount = Math.abs(rawAmount);
        isExpense = rawAmount < 0;
        category = 'Банковские операции';
        note = clean(cols[cols.length - 1]) || '';
      } else {
        // Generic CSV format: Date, Type, Category, Amount, Note
        const rawDate = clean(cols[0]);
        if (rawDate.match(/^\d{4}-\d{2}-\d{2}$/)) {
          date = rawDate;
        } else if (rawDate.includes('.')) {
          const parts = rawDate.split('.');
          if (parts.length === 3) date = `${parts[2]}-${parts[1].padStart(2, '0')}-${parts[0].padStart(2, '0')}`;
        }
        const typeStr = clean(cols[1]).toLowerCase();
        isExpense = !typeStr.includes('доход') && !typeStr.includes('income');
        category = clean(cols[2]) || (isExpense ? 'Другие расходы' : 'Прочие доходы');
        amount = Math.abs(parseFloat((clean(cols[3]) || '0').replace(',', '.').replace(/[^\d.-]/g, '')));
        note = clean(cols[4]) || '';
      }

      if (Number.isFinite(amount) && amount > 0) {
        result.push({
          id: `imp_${Date.now()}_${i}`,
          amount,
          type: isExpense ? 'expense' : 'income',
          category,
          date,
          timestamp: new Date(date).getTime() || Date.now(),
          walletId: defaultWalletId,
          note: note || `Импорт: ${bank.toUpperCase()}`,
        });
      }
    } catch (err: unknown) {
      const message = err instanceof Error ? err.message : String(err);
      errors.push(`Строка ${i + 1}: ${message}`);
    }
  }

  return { transactions: result, errors };
}
