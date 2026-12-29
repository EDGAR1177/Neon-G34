"""Usa o app no Android 15 emulado, com o Shizuku real, tocando nos botoes. So roda no CI."""
import glob, re, subprocess, sys, time
import xml.etree.ElementTree as ET

APP, GAME, BG = "com.g34.optimizer", "com.neonx.testgame", "com.neonx.testbg"
SHIZUKU = "moe.shizuku.privileged.api"
results = []


def adb(*args, timeout=120):
    r = subprocess.run(["adb", *args], capture_output=True, text=True, errors="replace", timeout=timeout)
    return (r.stdout + r.stderr).strip()


def sh(command, timeout=120):
    return adb("shell", command, timeout=timeout)


def check(name, ok, detail=""):
    results.append((name, bool(ok)))
    print(("PASSOU " if ok else "FALHOU ") + name + (f"  [{detail}]" if detail else ""), flush=True)


def nodes():
    for _ in range(4):
        sh("rm -f /sdcard/ui.xml; uiautomator dump /sdcard/ui.xml")
        xml = sh("cat /sdcard/ui.xml")
        if xml.startswith("<?xml"):
            return list(ET.fromstring(xml.encode()).iter("node"))
        time.sleep(1)
    return []


def screen():
    return "\n".join(n.get("text") for n in nodes() if n.get("text"))


def swipe(start, end):
    """Rolagem proporcional ao tamanho da tela do emulador."""
    w, h = map(int, re.findall(r"(\d+)x(\d+)", sh("wm size"))[-1])
    sh(f"input swipe {w // 2} {int(h * start)} {w // 2} {int(h * end)} 300")
    time.sleep(1)


def tap(text, scroll=True, wait=2, exact=False):
    """Toca no primeiro elemento cujo texto contem 'text' (sem diferenciar maiusculas)."""
    for attempt in range(7):
        for n in nodes():
            found = n.get("text", "").lower()
            if found == text.lower() if exact else text.lower() in found:
                x1, y1, x2, y2 = map(int, re.findall(r"\d+", n.get("bounds")))
                sh(f"input tap {(x1 + x2) // 2} {(y1 + y2) // 2}")
                time.sleep(wait)
                return True
        if not scroll:
            time.sleep(1)
        elif attempt < 4:
            swipe(0.75, 0.35)
        else:
            swipe(0.35, 0.75)
    print(f"(nao achei '{text}' na tela)\n{screen()}", flush=True)
    return False


def top():
    for _ in range(4):
        swipe(0.3, 0.9)


def open_app():
    sh(f"am start -n {APP}/.MainActivity")
    time.sleep(4)
    top()


def home(seconds=2):
    sh("input keyevent KEYCODE_HOME")
    time.sleep(seconds)


def wait_for(condition, seconds):
    end = time.time() + seconds
    while time.time() < end:
        if condition():
            return True
        time.sleep(3)
    return condition()


def start_shizuku():
    path = sh(f"pm path {SHIZUKU}").splitlines()[0].split(":", 1)[1]
    print(sh(path.rsplit("/", 1)[0] + "/lib/x86_64/libshizuku.so")[-400:], flush=True)
    time.sleep(5)


def stop_shizuku():
    sh("pkill -f shizuku_server")
    time.sleep(4)


def appop():
    """'default' e 'sem ajuste' sao a mesma coisa para o Android."""
    out = sh(f"cmd appops get {BG} RUN_ANY_IN_BACKGROUND")
    found = re.search(r"RUN_ANY_IN_BACKGROUND: (\w+)", out)
    return found.group(1) if found else "default"


def state():
    """Tudo que o otimizador pode mudar, lido direto do Android."""
    return {
        "appops": appop(),
        "bucket": sh(f"am get-standby-bucket {BG}"),
        "mode": sh(f"cmd game list-modes {GAME}"),
        "configs": sh(f"cmd game list-configs {GAME}").replace("\n", " "),
        "overlay": sh(f"device_config get game_overlay {GAME}"),
        "peak": sh("settings get system peak_refresh_rate"),
        "min": sh("settings get system min_refresh_rate"),
        "bright": sh("settings get system screen_brightness_mode"),
    }


def applied(s, scaling="-1.0"):
    return {
        "segundo plano ignore": s["appops"] == "ignore",
        "faixa rare ou mais restrita": int(s["bucket"]) >= 40,
        "modo performance": "current mode: performance" in s["mode"],
        "overlay 60 FPS": f"Game Mode:2,Scaling:{scaling},Use Angle:false,Fps:60" in s["configs"],
        "tela 60 Hz": s["peak"] == "60.0" and s["min"] == "60.0",
    }


def report():
    xml = sh(f"run-as {APP} cat shared_prefs/neon.xml")
    try:
        for node in ET.fromstring(xml.encode()):
            if node.get("name") == "report":
                return node.text or ""
    except ET.ParseError:
        pass
    return ""


def press(button, title, seconds=420):
    """Toca no botao e espera um relatorio novo."""
    before = report()
    tap(button)
    wait_for(lambda: report() != before and title in report(), seconds)
    text = report()
    print(text, flush=True)
    return text


def script(args):
    out = sh(f"BG_APPS={BG} sh /data/local/tmp/neon.sh {args}", timeout=900)
    print(out, flush=True)
    return out


adb("wait-for-device")
sh("wm density 120")
sh("settings put system screen_off_timeout 1800000")
shizuku_apk = glob.glob("shizuku/*.apk")[0]
for apk in [shizuku_apk, "app/build/outputs/apk/debug/app-debug.apk",
            "testgame/build/outputs/apk/game/debug/testgame-game-debug.apk",
            "testgame/build/outputs/apk/bg/debug/testgame-bg-debug.apk"]:
    check("instalar " + apk.split("/")[-1], "Success" in adb("install", "-r", apk, timeout=300))
adb("push", "scripts/neon_g34_optimize.sh", "/data/local/tmp/neon.sh")
adb("logcat", "-c")
sh(f"monkey -p {BG} 1")
time.sleep(3)
home()
sh("settings put system screen_brightness_mode 1")
original = state()
print("ORIGINAL", original, flush=True)

open_app()
check("app abre", "Otimizar Agora" in screen(), screen()[:300])
start_shizuku()
open_app()
tap("Otimizar Agora")
granted = tap("Allow all the time", scroll=False, wait=4)
open_app()
check("Shizuku autorizado", granted and "Shizuku: autorizado" in screen(), screen()[:300])

tap("Jogo: escolher")
tap(GAME, wait=3)
check("seletor de jogo", "Jogo: Jogo Teste" in screen(), screen()[:300])
top()
tap("Apps limitados em segundo plano")
tap("Fundo Teste")
tap("Salvar", scroll=False)

# 1a otimizacao: sem WRITE_SETTINGS
top()
text = press("Otimizar Agora", "OTIMIZAÇÃO")
now = state()
print("DEPOIS", now, flush=True)
for name, ok in applied(now).items():
    check("app: " + name, ok, str(now))
check("app: brilho pede permissao", "[NEEDS_PERMISSION] brilho_automatico" in text)
check("app: nao instalados sao ignorados", "nao instalado" in text)
check("app: sem ERRO_REAL", "ERRO_REAL: 0" in text)

sh(f"appops set {APP} WRITE_SETTINGS allow")
open_app()
text = press("Otimizar Agora", "OTIMIZAÇÃO")
check("app: brilho automatico desligado", state()["bright"] == "0", state()["bright"])
check("app: segunda vez reconhece o que ja estava", "[JA_ESTAVA] appops " + BG in text)

tap("Abrir jogo")
time.sleep(6)
playing = state()
check("jogo abre com o perfil ativo", all(applied(playing).values()), str(playing))

open_app()
tap("Copiar Relatório de Prova")
check("copiar relatorio", "copiado" in screen(), screen()[:200])
tap("OK", scroll=False, exact=True)

sh("cmd thermalservice override-status 3")
open_app()
tap("Diagnóstico térmico", wait=6)
found = ""
for _ in range(8):
    found += screen()
    swipe(0.75, 0.35)
check("diagnostico acusa throttling", "THERMAL_THROTTLE_ACTIVE" in found, found[-400:])
sh("cmd thermalservice reset")

# Reinicio: o original continua salvo
adb("reboot")
time.sleep(15)
adb("wait-for-device", timeout=300)
wait_for(lambda: sh("getprop sys.boot_completed") == "1", 300)
time.sleep(30)
sh("input keyevent KEYCODE_WAKEUP")
sh("wm dismiss-keyguard")
open_app()
tap("Restaurar Padrão")
check("sem Shizuku nao restaura e avisa", "Abra o Shizuku" in screen(), screen()[:200])
tap("OK", scroll=False, exact=True)
start_shizuku()
open_app()
text = press("Restaurar Padrão", "RESTAURAÇÃO", 180)
now = state()
print("RESTAURADO", now, flush=True)
for key in original:
    if key == "bucket":  # o Android reclassifica sozinho; so nao pode continuar em rare
        check("restaura faixa", now[key] != "40", now[key])
    else:
        check("restaura " + key, now[key] == original[key], f"{original[key]} -> {now[key]}")
check("restauracao sem ERRO_REAL", "ERRO_REAL: 0" in text)

# Script .sh, com escala 0.80
out = script(f"{GAME} 0.8")
now = state()
for name, ok in applied(now, "0.8").items():
    check("sh: " + name, ok, str(now))
check("sh: sem ERRO_REAL", "ERRO_REAL: 0" in out)
out = script("--restore")
now = state()
for key in ["appops", "mode", "configs", "overlay", "peak", "min", "bright"]:
    check("sh restaura " + key, now[key] == original[key], f"{original[key]} -> {now[key]}")

# Jogo que ja vem com ajustes (caso do Roblox no G34)
sh(f"device_config put game_overlay {GAME} mode=2,downscaleFactor=0.7,fps=90:mode=3,downscaleFactor=0.5")
time.sleep(5)
sh(f"cmd game set --mode 2 --downscale 0.9 --fps 90 {GAME}")
before = state()
print("COM AJUSTE ANTERIOR", before, flush=True)
script(f"{GAME} 1.00")
now = state()
check("ajuste anterior: resolucao cheia a 60 FPS", applied(now)["overlay 60 FPS"], now["configs"])
check("ajuste anterior: outros modos mantidos", "Scaling:0.5" in now["configs"], now["configs"])
script("--restore")
now = state()
check("ajuste anterior devolvido", now["configs"] == before["configs"] and now["overlay"] == before["overlay"],
      f"{before['configs']} | {before['overlay']} -> {now['configs']} | {now['overlay']}")

crash = adb("logcat", "-d", "-s", "AndroidRuntime:E")
check("nenhum travamento do app", APP not in crash, crash[-1500:])
ok = sum(1 for _, passed in results if passed)
print(f"RESUMO: {ok} de {len(results)} passaram")
for name, passed in results:
    if not passed:
        print("  falhou: " + name)
sys.exit(0 if ok == len(results) else 1)
