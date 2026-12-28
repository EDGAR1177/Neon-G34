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


def tap(text, scroll=True, wait=2):
    """Toca no primeiro elemento cujo texto contem 'text' (sem diferenciar maiusculas)."""
    for attempt in range(7):
        for n in nodes():
            if text.lower() in n.get("text", "").lower():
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
check("2 pede a escolha dos apps", "Fundo Teste" in text, text[:300])
tap("Fundo Teste", scroll=True, wait=1)
tap("Salvar", scroll=False, wait=4)
text = status()
check("2 ativado", "DESATIVAR ESTABILIDADE GAMER" in text and "habilitada" in text, text[:400])
check("2 servico rodando", service_running())
check("2 nada alterado fora de jogo", not restricted() and bucket() == original_bucket, background_op())

# Liga o Nao perturbe
tap("Não perturbe nos jogos")
tap("Ligar", scroll=False)

# 5, 6, 7, 8. Deteccao, execucao, confirmacao, monitoramento
home()
sh(f"am start -n {GAME}/com.neonx.test.Main")
check("5/6 jogo detectado e app de fundo restrito", wait_for(restricted, 45), background_op())
print("faixa durante o jogo:", bucket(), "| zen:", zen())
check("6 Nao perturbe ligado no jogo", wait_for(lambda: zen() == "1", 15), zen())
time.sleep(100)

# 10. Sair restaura
home()
check("10 sair do jogo restaura o segundo plano", wait_for(lambda: not restricted(), 60), background_op())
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
check("8 FPS medido", "Origem do FPS: MEDIDO" in first)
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

# 6, 7. Memoria apertada: encerrar cache e compactar
def available():
    return int(re.search(r"MemAvailable:\s+(\d+)", sh("cat /proc/meminfo")).group(1)) // 1024


home()
sh(f"cmd notification allow_listener {BG}/com.neonx.test.Hog")
time.sleep(3)
sh(f"am start -n {BG}/com.neonx.test.Main --ei mb 700")
time.sleep(12)
home(5)
print("MEMORIA disponivel antes:", available(), "MB")
print("PSI real:", sh("cat /proc/pressure/memory"))
print(sh("ps -A -o NAME,RSS | grep neonx"))
def memory_session(psi):
    """Abre o jogo, espera, sai e devolve o relatorio e as linhas de memoria da ultima sessao."""
    home()
    sh("settings put global neonx_test_psi " + str(psi))
    sh(f"am start -n {GAME}/com.neonx.test.Main")
    check(f"6 sessao aplica (PSI simulado {psi})", wait_for(restricted, 45), background_op())
    time.sleep(45)
    home(25)
    open_app()
    text = report()
    session = text.split("== SHIZUKU ==")[0]
    lines = [l.strip() for l in session.splitlines() if re.search("encerrar|compactar|pressão|mantido|liberar", l)]
    print(f"OPERACOES DE MEMORIA (PSI {psi}):\n" + "\n".join(lines))
    return lines


# Pouca RAM livre (abaixo dos antigos 40%), mas sem pressao: nada pode ser encerrado.
processes = sh("ps -A -o NAME | grep neonx.testbg")
total = int(re.search(r"MemTotal:\s+(\d+)", sh("cat /proc/meminfo")).group(1)) // 1024
check("R cenario tem menos de 40% livre", available() * 100 < total * 40, f"{available()} de {total} MB")
lines = memory_session(0)
check("R sem pressao: decisao registrada", any("sem pressão de memória" in l for l in lines))
check("R sem pressao: nada encerrado nem compactado",
      not any("encerrar cache" in l or "compactar " + BG in l for l in lines))
check("R sem pressao: processos continuam abertos", "testbg:hog" in sh("ps -A -o NAME | grep neonx.testbg"))

lines = memory_session(25)
print(sh("ps -A -o NAME,RSS | grep neonx"))
check("R com pressao: detectada", any("pressão de memória detectada" in l for l in lines))
check("7 encerrar cache confirmado por contagem", any(l.startswith("CONFIRMADA | encerrar cache") for l in lines))
check("7 compactacao: resultado medido", any("compactar " + BG in l for l in lines))
sh("settings delete global neonx_test_psi")

# Sem simulacao: o PSI verdadeiro, lido atraves do Shizuku.
home()
sh(f"am start -n {GAME}/com.neonx.test.Main")
wait_for(restricted, 45)
time.sleep(20)
home(25)
open_app()
text = report().split("== SHIZUKU ==")[0]
real = [l.strip() for l in text.splitlines() if "PSI:" in l]
print("PSI REAL NO RELATORIO:", real)
# Se o Android negar a leitura ao shell, o app tem que dizer "indisponivel" e nao encerrar nada.
denied = "Permission denied" in sh("cat /proc/pressure/memory")
check("R PSI real: relatorio diz o que o Android permite",
      any(("PSI: indisponível" in l) if denied else re.search(r"PSI: \d+\.\d\d%", l) for l in real))
check("R PSI real: sem sinal de pressao nada e encerrado",
      not re.search("encerrar cache|compactar " + BG, text))

# 11. Desativar com o app aberto
open_app()
tap("DESATIVAR ESTABILIDADE")
text = status()
check("2 desativado", "ATIVAR ESTABILIDADE GAMER" in text and "desativada" in text, text[:300])
check("2 servico parado", wait_for(lambda: not service_running(), 30))
home()
sh(f"am start -n {GAME}/com.neonx.test.Main")
time.sleep(25)
check("2 desativado nao mexe em nada", not restricted() and zen() == original_zen, background_op())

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
