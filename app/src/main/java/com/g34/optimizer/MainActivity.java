package com.g34.optimizer;

import android.Manifest;
import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ComponentName;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.view.Gravity;
import android.os.Build;
import android.os.Bundle;
import android.os.IBinder;
import android.os.PowerManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.TextView;

import rikka.shizuku.Shizuku;

public class MainActivity extends Activity {
    private static final String[] PROFILES = {"Economia", "Equilibrado", "Extreme", "FPS Boost"};

    private static final int BACKGROUND = 0xFF07112B;
    private static final int CARD = 0xFF10214A;
    private static final int BLUE = 0xFF2457E6;
    private static final int LIGHT_BLUE = 0xFF5AA9FF;

    private TextView shizukuState, serviceState, report;
    private EditText gamePackage;
    private Button serviceButton;
    private IDiagnostics diagnostics;
    private Shizuku.UserServiceArgs serviceArgs;

    private final Shizuku.OnBinderReceivedListener onBinder = this::refresh;
    private final Shizuku.OnBinderDeadListener onDead = () -> {
        diagnostics = null;
        refresh();
    };
    private final Shizuku.OnRequestPermissionResultListener onPermission = (code, result) -> refresh();

    private final ServiceConnection connection = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder binder) {
            diagnostics = IDiagnostics.Stub.asInterface(binder);
            runDiagnostics();
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            diagnostics = null;
        }
    };

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        serviceArgs = new Shizuku.UserServiceArgs(
                new ComponentName(getPackageName(), DiagnosticsUserService.class.getName()))
                .daemon(false)
                .processNameSuffix("diag")
                .version(2);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (20 * getResources().getDisplayMetrics().density);
        root.setPadding(pad, pad * 2, pad, pad);

        getWindow().setStatusBarColor(BACKGROUND);
        getWindow().setNavigationBarColor(BACKGROUND);
        TextView title = text(root, "NEON G34");
        title.setTextSize(34);
        title.setTextColor(LIGHT_BLUE);
        title.setLetterSpacing(0.15f);
        title.setShadowLayer(24, 0, 0, BLUE);
        shizukuState = text(root, "");
        button(root, "Autorizar Shizuku", this::askPermission);

        text(root, "Perfil (nesta versao ainda nao altera nada no aparelho):");
        SharedPreferences prefs = getSharedPreferences("app", MODE_PRIVATE);
        RadioGroup group = new RadioGroup(this);
        for (int i = 0; i < PROFILES.length; i++) {
            RadioButton option = new RadioButton(this);
            option.setId(i + 1);
            option.setText(PROFILES[i]);
            option.setTextSize(18);
            option.setTextColor(Color.WHITE);
            option.setButtonDrawable(null);
            option.setGravity(Gravity.CENTER);
            option.setPadding(0, dp(16), 0, dp(16));
            StateListDrawable look = new StateListDrawable();
            look.addState(new int[]{android.R.attr.state_checked}, card(BLUE, LIGHT_BLUE));
            look.addState(new int[]{}, card(CARD, BLUE));
            option.setBackground(look);
            RadioGroup.LayoutParams space = new RadioGroup.LayoutParams(
                    RadioGroup.LayoutParams.MATCH_PARENT, RadioGroup.LayoutParams.WRAP_CONTENT);
            space.setMargins(0, dp(6), 0, dp(6));
            option.setLayoutParams(space);
            group.addView(option);
        }
        group.check(prefs.getInt("profile", 2));
        group.setOnCheckedChangeListener((g, id) -> prefs.edit().putInt("profile", id).apply());
        root.addView(group);

        serviceState = text(root, "");
        serviceButton = button(root, "", this::toggleService);

        Button restore = button(root, "Restaurar configuracoes (nada foi alterado)", () -> { });
        restore.setEnabled(false);

        gamePackage = new EditText(this);
        gamePackage.setHint("Pacote do jogo (opcional)");
        gamePackage.setSingleLine(true);
        root.addView(gamePackage);
        button(root, "Fazer diagnostico (somente leitura)", this::diagnose);
        button(root, "Copiar resultado", () -> getSystemService(ClipboardManager.class)
                .setPrimaryClip(ClipData.newPlainText("diagnostico", report.getText())));
        report = text(root, "");
        report.setTextIsSelectable(true);

        ScrollView scroll = new ScrollView(this);
        scroll.addView(root);
        FrameLayout screen = new FrameLayout(this);
        screen.setBackgroundColor(BACKGROUND);
        screen.addView(new ParticlesView(this));
        screen.addView(scroll);
        setContentView(screen);

        if (Build.VERSION.SDK_INT >= 33) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);
        }
        Shizuku.addBinderReceivedListenerSticky(onBinder);
        Shizuku.addBinderDeadListener(onDead);
        Shizuku.addRequestPermissionResultListener(onPermission);
    }

    @Override
    protected void onResume() {
        super.onResume();
        refresh();
    }

    @Override
    protected void onDestroy() {
        Shizuku.removeBinderReceivedListener(onBinder);
        Shizuku.removeBinderDeadListener(onDead);
        Shizuku.removeRequestPermissionResultListener(onPermission);
        if (diagnostics != null && Shizuku.pingBinder()) {
            Shizuku.unbindUserService(serviceArgs, connection, true);
        }
        super.onDestroy();
    }

    private boolean authorized() {
        return Shizuku.pingBinder() && !Shizuku.isPreV11()
                && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED;
    }

    private void refresh() {
        String state = !Shizuku.pingBinder() ? "desconectado (abra o Shizuku e inicie o servico)"
                : authorized() ? "conectado e autorizado" : "conectado, falta autorizar";
        shizukuState.setText("Shizuku: " + state);
        serviceState.setText("Servico: " + (MonitorService.running ? "ativo" : "parado"));
        serviceButton.setText(MonitorService.running ? "Parar servico" : "Iniciar servico");
    }

    private void askPermission() {
        if (Shizuku.pingBinder() && !Shizuku.isPreV11() && !authorized()) {
            Shizuku.requestPermission(1);
        }
        refresh();
    }

    private void toggleService() {
        Intent intent = new Intent(this, MonitorService.class);
        if (MonitorService.running) {
            stopService(intent);
        } else {
            startForegroundService(intent);
        }
        serviceState.postDelayed(this::refresh, 500);
    }

    private void diagnose() {
        if (!authorized()) {
            report.setText(localReport() + "\nShizuku indisponivel: diagnostico parcial.");
        } else if (diagnostics == null) {
            report.setText("Conectando ao Shizuku...");
            Shizuku.bindUserService(serviceArgs, connection);
        } else {
            runDiagnostics();
        }
    }

    private String localReport() {
        PowerManager power = getSystemService(PowerManager.class);
        return "Modelo: " + Build.MODEL + "\nAndroid: " + Build.VERSION.RELEASE
                + "\nEstado termico: " + MonitorService.thermalName(power.getCurrentThermalStatus())
                + "\nFolga termica: " + power.getThermalHeadroom(0) + " (NaN = sem dados)\n";
    }

    private void runDiagnostics() {
        IDiagnostics service = diagnostics;
        if (service == null) return;
        String local = localReport();
        String game = gamePackage.getText().toString().trim();
        report.setText("Lendo...");
        new Thread(() -> {
            String result;
            try {
                result = service.diagnose(game);
            } catch (Exception e) {
                result = "Falha: " + e;
            }
            String text = local + result;
            runOnUiThread(() -> report.setText(text));
        }).start();
    }

    private int dp(int value) {
        return (int) (value * getResources().getDisplayMetrics().density);
    }

    private GradientDrawable card(int fill, int border) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(fill);
        shape.setCornerRadius(dp(16));
        shape.setStroke(dp(2), border);
        return shape;
    }

    private TextView text(LinearLayout parent, String value) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextColor(Color.WHITE);
        view.setPadding(0, 16, 0, 8);
        parent.addView(view);
        return view;
    }

    private Button button(LinearLayout parent, String label, Runnable action) {
        Button view = new Button(this);
        view.setText(label);
        view.setOnClickListener(v -> action.run());
        view.setTextColor(Color.WHITE);
        view.setAllCaps(false);
        view.setBackground(card(CARD, LIGHT_BLUE));
        LinearLayout.LayoutParams space = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        space.setMargins(0, dp(6), 0, dp(6));
        parent.addView(view, space);
        return view;
    }
}
