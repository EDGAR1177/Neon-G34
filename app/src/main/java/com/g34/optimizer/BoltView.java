package com.g34.optimizer;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.View;
import android.view.animation.LinearInterpolator;

/**
 * Botao NEON X: raio dentro de um circulo. Ao ativar, o anel se completa com uma contagem
 * translucida por cima do raio. E so o visual da ativacao; o que foi feito aparece no estado abaixo.
 */
public class BoltView extends View {
    private static final int BLUE = 0xFF2457E6, LIGHT = 0xFF5AA9FF, PALE = 0xFF9FE0FF, DARK = 0xFF10214A;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path bolt = new Path();
    private final RectF ring = new RectF();
    private boolean active;
    private float progress = 1; // 1 = sem contagem em andamento
    private ValueAnimator animator;

    public BoltView(Context context) {
        super(context);
        setClickable(true);
    }

    void setActive(boolean value) {
        if (value == active) return;
        active = value;
        if (!value && animator != null) animator.cancel();
        if (!value) progress = 1;
        setContentDescription(value ? "Estabilidade gamer ligada" : "Estabilidade gamer desligada");
        invalidate();
    }

    /** Contagem de 3 segundos. */
    void countdown() {
        if (animator != null) animator.cancel();
        animator = ValueAnimator.ofFloat(0, 1);
        animator.setDuration(3000);
        animator.setInterpolator(new LinearInterpolator());
        animator.addUpdateListener(a -> {
            progress = (float) a.getAnimatedValue();
            invalidate();
        });
        animator.start();
    }

    @Override
    protected void onDetachedFromWindow() {
        if (animator != null) animator.cancel();
        progress = 1;
        super.onDetachedFromWindow();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float size = Math.min(getWidth(), getHeight());
        float cx = getWidth() / 2f, cy = getHeight() / 2f, radius = size * 0.42f;
        boolean counting = progress < 1;

        paint.setStyle(Paint.Style.FILL);
        paint.setColor(active ? BLUE : DARK);
        paint.setAlpha(active ? 60 : 255);
        canvas.drawCircle(cx, cy, radius, paint);

        // Brilho e trilho do anel
        paint.setStyle(Paint.Style.STROKE);
        paint.setColor(BLUE);
        paint.setAlpha(active ? 90 : 40);
        paint.setStrokeWidth(size * 0.09f);
        canvas.drawCircle(cx, cy, radius, paint);
        paint.setColor(LIGHT);
        paint.setAlpha(active && !counting ? 255 : 70);
        paint.setStrokeWidth(size * 0.03f);
        canvas.drawCircle(cx, cy, radius, paint);
        if (counting) {
            ring.set(cx - radius, cy - radius, cx + radius, cy + radius);
            paint.setColor(PALE);
            paint.setStrokeCap(Paint.Cap.ROUND);
            canvas.drawArc(ring, -90, 360 * progress, false, paint);
            paint.setStrokeCap(Paint.Cap.BUTT);
        }

        bolt.reset();
        bolt.moveTo(cx + size * 0.07f, cy - size * 0.30f);
        bolt.lineTo(cx - size * 0.17f, cy + size * 0.04f);
        bolt.lineTo(cx - size * 0.01f, cy + size * 0.04f);
        bolt.lineTo(cx - size * 0.07f, cy + size * 0.30f);
        bolt.lineTo(cx + size * 0.17f, cy - size * 0.06f);
        bolt.lineTo(cx + size * 0.01f, cy - size * 0.06f);
        bolt.close();
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(active ? PALE : LIGHT);
        paint.setAlpha(active ? 255 : 150);
        canvas.drawPath(bolt, paint);

        if (counting) {
            paint.setColor(0xFFFFFFFF);
            paint.setAlpha(140); // o raio continua visivel por tras
            paint.setTextSize(size * 0.36f);
            paint.setTextAlign(Paint.Align.CENTER);
            paint.setFakeBoldText(true);
            int number = (int) Math.ceil((1 - progress) * 3);
            canvas.drawText(String.valueOf(Math.max(1, number)), cx,
                    cy - (paint.ascent() + paint.descent()) / 2, paint);
            paint.setFakeBoldText(false);
        }
    }
}
