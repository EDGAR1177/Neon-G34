package com.g34.optimizer;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.os.SystemClock;
import android.view.View;

import java.util.Random;

/** Particulas azuis no fundo, a cerca de 30 quadros por segundo e so com a tela visivel. */
public class ParticlesView extends View {
    private static final int COUNT = 36;
    private static final int[] COLORS = {0xFF5AA9FF, 0xFF9FE0FF, 0xFF2457E6};

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float[][] particles = new float[COUNT][4]; // x, fase, raio, velocidade

    public ParticlesView(Context context) {
        super(context);
        Random random = new Random();
        float density = getResources().getDisplayMetrics().density;
        for (float[] p : particles) {
            p[0] = random.nextFloat();
            p[1] = random.nextFloat();
            p[2] = (1.5f + random.nextFloat() * 2.5f) * density;
            p[3] = 0.02f + random.nextFloat() * 0.04f; // fracao da tela por segundo
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float seconds = (SystemClock.uptimeMillis() % 1_000_000L) / 1000f;
        for (int i = 0; i < COUNT; i++) {
            float[] p = particles[i];
            float progress = (p[1] + seconds * p[3]) % 1f;
            float x = p[0] * getWidth() + (float) Math.sin(seconds + i) * p[2] * 3;
            float y = (1f - progress) * getHeight();
            int alpha = (int) (170 * Math.sin(Math.PI * progress)); // aparece e some suave
            paint.setColor(COLORS[i % COLORS.length]);
            paint.setAlpha(alpha / 4);
            canvas.drawCircle(x, y, p[2] * 2.5f, paint); // brilho
            paint.setAlpha(alpha);
            canvas.drawCircle(x, y, p[2], paint);
        }
        postInvalidateDelayed(33);
    }
}
