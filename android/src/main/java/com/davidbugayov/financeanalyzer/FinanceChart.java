package com.davidbugayov.financeanalyzer;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;

import java.util.Arrays;

final class FinanceChart extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final String[] labels;
    private final double[] expenses;
    private final double[] income;
    private final float density;
    private final float scaledDensity;

    FinanceChart(Context context, String[] labels, double[] expenses, double[] income) {
        super(context);
        this.labels = labels;
        this.expenses = expenses;
        this.income = income;
        density = getResources().getDisplayMetrics().density;
        scaledDensity = getResources().getDisplayMetrics().scaledDensity;
        setContentDescription(income == null ? "График прогноза расходов" : "График доходов и расходов по месяцам");
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float left = 18 * density;
        float right = getWidth() - left;
        float top = 14 * density;
        float bottom = getHeight() - 24 * density;
        if (right <= left || bottom <= top) return;
        double max = Math.max(1, Arrays.stream(expenses).max().orElse(0));
        if (income != null) max = Math.max(max, Arrays.stream(income).max().orElse(0));
        paint.setStyle(Paint.Style.FILL);
        paint.setStrokeWidth(density);
        paint.setColor(0xffdce9e3);
        for (int i = 0; i < 4; i++) {
            float y = top + (bottom - top) * i / 3;
            canvas.drawLine(left, y, right, y, paint);
        }
        float step = (right - left) / Math.max(1, labels.length - 1);
        series(canvas, expenses, income == null ? FinanceActivity.EMERALD : FinanceActivity.RED, max, left, step, top, bottom);
        if (income != null) series(canvas, income, FinanceActivity.EMERALD, max, left, step, top, bottom);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(FinanceActivity.MUTED);
        paint.setTextSize(Math.min(11 * scaledDensity, step / 3));
        paint.setTextAlign(Paint.Align.CENTER);
        for (int i = 0; i < labels.length; i++) canvas.drawText(labels[i], left + step * i, bottom + 18 * density, paint);
    }

    private void series(Canvas canvas, double[] amounts, int color, double max, float left, float step, float top, float bottom) {
        Path line = new Path();
        for (int i = 0; i < amounts.length; i++) {
            float x = left + step * i;
            float y = bottom - (bottom - top) * (float) (Math.max(0, amounts[i]) / max);
            if (i == 0) line.moveTo(x, y);
            else line.lineTo(x, y);
        }
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(2.5f * density);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setColor(color);
        canvas.drawPath(line, paint);
        paint.setStyle(Paint.Style.FILL);
        for (int i = 0; i < amounts.length; i++) {
            float x = left + step * i;
            float y = bottom - (bottom - top) * (float) (Math.max(0, amounts[i]) / max);
            canvas.drawCircle(x, y, 3 * density, paint);
        }
    }
}
