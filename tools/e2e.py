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
    if "Mais opções" in screen():
        tap("Mais opções", scroll=False)


def game_mode():
    return sh(f"cmd game list-modes {GAME}")


def scaled():
    """Linha do Android sobre reducao de resolucao para o jogo."""
    return sh("dumpsys platform_compat | grep 'name=DOWNSCALED;'")


def home(seconds=2):
    sh("input keyevent KEYCODE_HOME")
    time.sleep(seconds)


def background_op():
    return sh(f"cmd appops get {BG} RUN_ANY_IN_BACKGROUND").replace("\n", " ")


def restricted():
    return "ignore" in background_op().split(";")[0]


def bucket():
    return sh(f"am get-standby-bucket {BG}")


def zen():
    return sh("settings get global zen_mode")


def wait_for(condition, seconds):
    end = time.time() + seconds
    while time.time() < end:
        if condition():
            return True
        time.sleep(3)
    return condition()


def start_shizuku():
    path = sh(f"pm path {SHIZUKU}").splitlines()[0].split(":", 1)[1]
    out = sh(path.rsplit("/", 1)[0] + "/lib/x86_64/libshizuku.so")
    print(out[-600:], flush=True)
    time.sleep(5)


def stop_shizuku():
    sh("pkill -f shizuku_server")
    time.sleep(4)


def service_running():
    return "MonitorService" in sh(f"dumpsys activity services {APP}")


def status():
    top()
    return screen()


# 1. Instalacao e inicializacao
adb("wait-for-device")
sh("wm density 120")  # o emulador e pequeno (320x640); assim o estado cabe na tela
print("TELA:", sh("wm size"), sh("wm density"))
sh("settings put system screen_off_timeout 1800000")
shizuku_apk = glob.glob("shizuku/*.apk")[0]
for apk in [shizuku_apk, "app/build/outputs/apk/debug/app-debug.apk",
            "testgame/build/outputs/apk/game/debug/testgame-game-debug.apk",
            "testgame/build/outputs/apk/bg/debug/testgame-bg-debug.apk"]:
    check("1 instalar " + apk.split("/")[-1], "Success" in adb("install", "-r", apk, timeout=300))
sh(f"pm grant {APP} android.permission.POST_NOTIFICATIONS")
adb("logcat", "-c")
open_app()
text = screen()
check("1 app abre e mostra o modo unico", "ATIVAR ESTABILIDADE GAMER" in text, text[:200])
check("1 nao ha perfis antigos", not re.search("Economia|Extremo|Balanceado", text))

# 4. Sem Shizuku iniciado e sem autorizacao
check("4 informa Shizuku nao iniciado", "não iniciado" in text)
tap("ATIVAR ESTABILIDADE")
text = screen()
check("4 nao ativa sem Shizuku", "DESATIVAR" not in text and not restricted(), background_op())

sh(f"monkey -p {BG} 1")
time.sleep(3)
home()
original_op, original_bucket, original_zen = background_op(), bucket(), zen()
print("ORIGINAL", original_op, "| faixa", original_bucket, "| zen", original_zen)

start_shizuku()
open_app()
text = screen()
check("4 informa que falta autorizar", "falta autorizar" in text, text[:300])
tap("ATIVAR ESTABILIDADE")
denied = tap("Deny", scroll=False)
open_app()
text = screen()
check("4 pedido negado nao ativa nada", denied and "DESATIVAR" not in text and not restricted())

# 3. Shizuku autorizado
sh(f"am force-stop {APP}")
open_app()
tap("Autorizar Shizuku")
granted = tap("Allow all the time", scroll=False)
open_app()
text = screen()
check("3 Shizuku autorizado", granted and "conectado e autorizado" in text, text[:300])

# 2. Ativar
tap("ATIVAR ESTABILIDADE")
check("2 pede Acesso de uso", "Acesso de uso" in screen())
tap("Abrir", scroll=False, wait=4)
sh(f"appops set {APP} GET_USAGE_STATS allow")
sh("input keyevent KEYCODE_BACK")  # o usuario volta ao app; a ativacao continua sozinha
time.sleep(5)
text = screen()
check("2 ativa sem exigir escolha de apps", "DESATIVAR ESTABILIDADE GAMER" in text, text[:400])
tap("Escolher apps que nunca")
check("2 lista de protegidos abre", "nunca devem ser limitados" in screen(), screen()[:300])
tap("Cancelar", scroll=False)
text = status()
check("2 ativado", "DESATIVAR ESTABILIDADE GAMER" in text, text[:400])
check("2 servico rodando", service_running())
check("2 nada alterado fora de jogo", not restricted() and bucket() == original_bucket, background_op())

# Liga o Nao perturbe
tap("Não perturbe nos jogos")
tap("Ligar", scroll=False)

# 5, 6, 7, 8. Deteccao, execucao, confirmacao, monitoramento
home()
sh(f"am start -n {GAME}/com.neonx.test.Main")
check("5/6 jogo detectado e app de fundo restrito", wait_for(restricted, 45), background_op())
gms = sh("cmd appops get com.google.android.gms RUN_ANY_IN_BACKGROUND")
check("6 app do sistema nao e limitado", "ignore" not in gms, gms)
def game_config():
    return sh(f"cmd game list-configs {GAME}").replace("\n", " ")


def refresh_rate():
    return sh("settings get system peak_refresh_rate") + "|" + sh("settings get system min_refresh_rate")


check("6 limite de 60 FPS aplicado", wait_for(lambda: "Fps:60" in game_config(), 30), game_config())
check("6 tela em 60 Hz", wait_for(lambda: refresh_rate() == "60.0|60.0", 15), refresh_rate())

# Aquecimento simulado pelo proprio Android: 60 -> 45 -> 60 FPS.
sh("cmd thermalservice override-status 3")
check("12 aquecimento severo baixa para 45 FPS", wait_for(lambda: "Fps:45" in game_config(), 90), game_config())
sh("cmd thermalservice override-status 0")
time.sleep(30)
check("12 nao volta para 60 cedo demais", "Fps:45" in game_config(), game_config())
check("12 volta para 60 FPS depois de esfriar", wait_for(lambda: "Fps:60" in game_config(), 180), game_config())
sh("cmd thermalservice reset")
print("faixa durante o jogo:", bucket(), "| zen:", zen())
check("6 Nao perturbe ligado no jogo", wait_for(lambda: zen() == "1", 15), zen())
time.sleep(100)

# 10. Sair restaura
home()
check("10 sair do jogo restaura o segundo plano", wait_for(lambda: not restricted(), 60), background_op())
check("10 limite de FPS removido", wait_for(lambda: "current mode: standard" in game_mode(), 30), game_mode())
check("10 ajuste proprio apagado", "No intervention found" in game_config(), game_config())
check("10 tela restaurada", wait_for(lambda: refresh_rate() == "null|null", 30), refresh_rate())
check("10 faixa restaurada", wait_for(lambda: bucket() == original_bucket, 30), bucket())
check("10 Nao perturbe restaurado", wait_for(lambda: zen() == original_zen, 30), zen())
time.sleep(8)
open_app()
text = status()
m = re.search(r"Operações confirmadas \(última sessão\): (\d+)", text)
check("7 operacoes confirmadas na tela", m and int(m.group(1)) >= 2, text[:500])
check("10 sem ajustes ativos", "Ajustes ativos no aparelho: 0" in text)


# 9. Relatorio
def report():
    top()
    sh("rm -f /sdcard/Download/*.txt")
    tap("Gerar diagnóstico", wait=8)
    tap("Salvar em Downloads", scroll=False, wait=4)
    return sh("cat /sdcard/Download/*.txt")


first = report()
print("----- RELATORIO -----\n" + first + "\n----- FIM -----")
for part in ["Android", "Shizuku", GAME, "Duração", "Solicitadas", "Confirmadas", "CONCLUSÃO"]:
    check("9 relatorio contem " + part, part in first)
check("8 FPS nao instrumentado durante otimizacao", "FPS, slow frames e travamentos: NÃO MEDIDOS" in first and "Origem do FPS: MEDIDO" not in first)
check("8 sensores termicos lidos", "Sensores térmicos (máximos): \n" in first)

# 11. Shizuku cai durante o jogo
home()
sh(f"am start -n {GAME}/com.neonx.test.Main")
check("11 segunda sessao aplica", wait_for(restricted, 45), background_op())
stop_shizuku()
home(30)
check("11 sem Shizuku o ajuste continua (nao finge que restaurou)", restricted(), background_op())
open_app()
text = status()
check("11 avisa restauracao pendente", "RESTAURAÇÃO PENDENTE" in text, text[:500])
start_shizuku()
check("11 restaura quando o Shizuku volta", wait_for(lambda: not restricted(), 120), background_op())

# A limpeza de cache e a compactacao foram removidas do produto: nao fazem
# parte do motor Estabilidade Gamer e nao devem ser exigidas pelo E2E.

# 11. Desativar com o app aberto
open_app()
tap("DESATIVAR ESTABILIDADE")
text = status()
check("2 desativado", "ATIVAR ESTABILIDADE GAMER" in text and "desativado" in text, text[:300])
check("2 servico parado", wait_for(lambda: not service_running(), 30))
home()
sh(f"am start -n {GAME}/com.neonx.test.Main")
time.sleep(25)
check("2 desativado nao mexe em nada", not restricted() and zen() == original_zen, background_op())

# Jogo que ja vem com reducao de resolucao configurada (caso do Roblox no G34)
sh(f"device_config put game_overlay {GAME} mode=2,downscaleFactor=0.8,fps=90:mode=3,downscaleFactor=0.7")
time.sleep(5)
home()
sh(f"am force-stop {GAME}")
open_app()
if "DESATIVAR ESTABILIDADE" not in screen():
    tap("ATIVAR ESTABILIDADE")
    time.sleep(5)
home()
sh(f"am start -n {GAME}/com.neonx.test.Main")
check("15 aplica 60 FPS em jogo com ajuste de fabrica",
      wait_for(lambda: "current mode: custom" in game_mode() and "Fps:60" in game_config(), 60),
      game_mode() + " | " + game_config())
check("15 ajuste de fabrica continua guardado", "Scaling:0.8" in game_config(), game_config())
print("COMPAT:", scaled())
check("15 sem reducao de resolucao no modo do NEON", f"{GAME}=true" not in scaled(), scaled())
home()
check("15 volta ao modo anterior ao sair",
      wait_for(lambda: "current mode: standard" in game_mode(), 60), game_mode())
check("15 ajuste de fabrica intacto depois", "Scaling:0.8" in game_config() and "Scaling:0.7" in game_config(),
      game_config())
sh(f"am start -n {GAME}/com.neonx.test.Main")
check("15 aplica de novo na segunda partida",
      wait_for(lambda: "current mode: custom" in game_mode(), 60), game_mode())
home()
wait_for(lambda: "current mode: standard" in game_mode(), 60)
sh(f"am force-stop {GAME}")
sh(f"device_config delete game_overlay {GAME}")
sh(f"cmd game reset {GAME}")
open_app()
if "DESATIVAR ESTABILIDADE" in screen():
    tap("DESATIVAR ESTABILIDADE")

# Manutencao nativa (botao), com o monitoramento desligado e sem jogo aberto
home()
sh(f"am force-stop {GAME}")
open_app()
tap("Otimização nativa do jogo")
tap("Jogo Teste", scroll=False)
tap("Executar", scroll=False, wait=40, exact=True)
started = time.time()
found = ""
while time.time() - started < 360:  # o proprio app limita a 120 s + 180 s
    found = screen()
    if "Executando manutenção" not in found:
        break
    time.sleep(10)
print(f"manutencao levou {int(time.time() - started)} s", flush=True)
for _ in range(8):
    found += screen()
    swipe(0.75, 0.35)
check("13 manutencao nativa responde", "COMPILACAO DO JOGO" in found, found[-900:])
top()

# Reinicio do aparelho no meio de uma sessao
tap("ATIVAR ESTABILIDADE")
time.sleep(5)
home()
sh(f"am start -n {GAME}/com.neonx.test.Main")
check("14 sessao antes do reinicio", wait_for(restricted, 45), background_op())
time.sleep(30)
adb("reboot")
time.sleep(15)
adb("wait-for-device", timeout=300)
wait_for(lambda: sh("getprop sys.boot_completed") == "1", 300)
time.sleep(30)
sh("input keyevent KEYCODE_WAKEUP")
sh("wm dismiss-keyguard")
print("APOS REINICIO:", background_op(), "|", game_config(), "|", refresh_rate())
open_app()
time.sleep(25)
start_shizuku()
open_app()
check("14 restaura segundo plano apos reinicio", wait_for(lambda: not restricted(), 120), background_op())
check("14 restaura FPS apos reinicio", wait_for(lambda: "current mode: standard" in game_mode(), 60), game_mode())
check("14 restaura tela apos reinicio", wait_for(lambda: refresh_rate() == "null|null", 60), refresh_rate())
open_app()
if "DESATIVAR ESTABILIDADE" in screen():
    tap("DESATIVAR ESTABILIDADE")

# 11. Autorizacao revogada
home()
# A autorizacao e retirada dentro do proprio Shizuku, como o usuario faria.
sh(f"monkey -p {SHIZUKU} -c android.intent.category.LAUNCHER 1")
time.sleep(5)
print("TELA SHIZUKU:\n" + screen())
tap("uthorized", wait=3)
print("TELA SHIZUKU APPS:\n" + screen())
tap("Neon G34", wait=4)
open_app()
text = screen()
check("11 percebe autorizacao perdida", "falta autorizar" in text, text[:300])
tap("ATIVAR ESTABILIDADE")
tap("Deny", scroll=False)
open_app()
check("11 nao ativa sem autorizacao", "DESATIVAR" not in screen())

crash = sh("logcat -d -b crash")
check("11 nenhuma queda do app", APP not in crash, crash[-1500:])
print("FINAL", background_op(), "| faixa", bucket(), "| zen", zen())
failed = [n for n, ok in results if not ok]
print(f"RESUMO: {len(results) - len(failed)} de {len(results)} passaram")
for n in failed:
    print("  falhou:", n)
sys.exit(1 if failed else 0)
