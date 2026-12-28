package com.neonx.test;

import android.app.Activity;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.os.Bundle;
import android.view.View;
import android.view.WindowManager;

/** Desenha um quadro por vsync, para o contador do Android ter o que medir. */
public class Main extends Activity {
    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        setContentView(new Moving(this));
        // Teste de memoria apertada: ocupa RAM aqui e num segundo processo com servico em primeiro plano.
        int mb = getIntent().getIntExtra("mb", 0);
        if (mb > 0) {
            Hog.fill(100);
            startForegroundService(new android.content.Intent(this, Hog.class).putExtra("mb", mb));
        }
    }

    private static final class Moving extends View {
        private final Paint paint = new Paint();
        private int x;

        Moving(Context context) {
            super(context);
            paint.setColor(Color.CYAN);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            x = (x + 8) % Math.max(1, getWidth());
            canvas.drawColor(Color.BLACK);
            canvas.drawCircle(x, getHeight() / 2f, 60, paint);
            postInvalidateOnAnimation();
        }
    }
}
