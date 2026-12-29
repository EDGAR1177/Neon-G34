#!/system/bin/sh
# NEON G34 - otimizacao por jogo, rodando como usuario "shell" (adb shell ou rish do Shizuku).
#   sh neon_g34_optimize.sh com.pacote.do.jogo [escala 0.70 a 1.00]
#   sh neon_g34_optimize.sh --restore
# Variaveis: BG_APPS="pkg1 pkg2"  NEON_STATE=/caminho/estado
STATE="${NEON_STATE:-/data/local/tmp/neon_g34_state}"
BG_APPS="${BG_APPS:-com.zhiliaoapp.musically com.twitter.android com.instagram.android com.shopee.br}"
OPENNOW=com.opencloudgaming.opennow
OP=RUN_ANY_IN_BACKGROUND
N_OK=0 N_JA=0 N_SKIP=0 N_PERM=0 N_ERR=0

uid=$(id -u)
if [ "$uid" != 2000 ] && [ "$uid" != 0 ] && [ -z "$NEON_TEST" ]; then
  echo "NEEDS_PERMISSION: rode com 'adb shell' ou pelo rish do Shizuku." >&2
  exit 2
fi

report() { # status camada pacote antes pedido depois [obs]
  case $1 in
    APLICADO_CONFIRMADO) N_OK=$((N_OK+1));;
    JA_ESTAVA) N_JA=$((N_JA+1));;
    SKIPPED_UNSUPPORTED) N_SKIP=$((N_SKIP+1));;
    NEEDS_PERMISSION) N_PERM=$((N_PERM+1));;
    *) N_ERR=$((N_ERR+1));;
  esac
  echo "[$1] $2 $3"
  echo "    antes: $4 | pedido: $5 | depois: $6"
  [ -n "$7" ] && echo "    obs: $7"
}

# Estado: linhas "chave|original". O primeiro original nunca e sobrescrito.
saved() { [ -f "$STATE" ] && grep -q "^$1=" "$STATE"; }
remember() { saved "$1" || echo "$1=$2" >> "$STATE"; }
forget() { [ -f "$STATE" ] || return 0; grep -v "^$1=" "$STATE" > "$STATE.tmp"; mv "$STATE.tmp" "$STATE"; }

valid() { echo "$1" | grep -qE '^[A-Za-z][A-Za-z0-9_]*(\.[A-Za-z0-9_]+)+$'; }
installed() { pm path "$1" >/dev/null 2>&1; }
essential() {
  [ "$1" = "$OPENNOW" ] && return 0
  [ "$1" = moe.shizuku.privileged.api ] && return 0
  home=$(cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME 2>/dev/null | tail -n 1)
  [ "${home%%/*}" = "$1" ] && return 0
  ime=$(settings get secure default_input_method 2>/dev/null)
  [ "${ime%%/*}" = "$1" ]
}

appop() {
  out=$(cmd appops get "$1" $OP 2>/dev/null) || return 1
  v=$(echo "$out" | sed -n "s/^ *$OP: *\([a-z]*\).*/\1/p" | head -n 1)
  echo "${v:-default}"
}
bucket() { am get-standby-bucket "$1" 2>/dev/null; }
mode_now() { cmd game list-modes "$1" 2>/dev/null | sed -n 's/.*current mode: *\([a-z_]*\).*/\1/p' | head -n 1; }
perf_config() { # "escala fps" do modo 2, ou vazio
  cmd game list-configs "$1" 2>/dev/null | sed -n 's/.*\[Game Mode:2,Scaling:\([-0-9.]*\),Use Angle:[a-z]*,Fps:\([0-9]*\).*/\1 \2/p' | head -n 1
}
overlay_get() { device_config get game_overlay "$1" 2>/dev/null; }
overlay_put() {
  if [ "$2" = null ]; then device_config delete game_overlay "$1" >/dev/null 2>&1
  else device_config put game_overlay "$1" "$2" >/dev/null 2>&1; fi
}
setting() { settings get system "$1" 2>/dev/null; }
setting_put() {
  if [ "$2" = null ]; then settings delete system "$1" >/dev/null 2>&1
  else settings put system "$1" "$2" >/dev/null 2>&1; fi
}
same() { [ "$1" = "$2" ] || [ "${1%.0}" = "${2%.0}" ]; }
matches() { # "escala fps" escala_desejada
  [ -n "$1" ] || return 1
  [ "${1#* }" = 60 ] || return 1
  if [ "$2" = disable ]; then case "${1% *}" in -1*|1|1.0) return 0;; *) return 1;; esac
  else awk -v a="${1% *}" -v b="$2" 'BEGIN { d = a - b; if (d < 0) d = -d; exit !(d < 0.01) }'; fi
}

do_restore() {
  [ -s "$STATE" ] || { echo "Nada a restaurar."; return 0; }
  # Game Mode primeiro: o modo performance depende do overlay.
  { grep '^mode|' "$STATE"; grep -v '^mode|' "$STATE"; } > "$STATE.list"
  while IFS= read -r line <&3; do
    key=${line%%=*}; orig=${line#*=}; type=${key%%"|"*}; pkg=${key#*"|"}
    case $type in
      appops) cmd appops set "$pkg" $OP "$orig" >/dev/null 2>&1; now=$(appop "$pkg"); [ "$now" = "$orig" ];;
      standby) am set-standby-bucket "$pkg" "$orig" >/dev/null 2>&1; now=$(bucket "$pkg"); [ "$now" = "$orig" ];;
      mode) cmd game mode "$orig" "$pkg" >/dev/null 2>&1; now=$(mode_now "$pkg"); [ "$now" = "$orig" ];;
      setting) setting_put "$pkg" "$orig"; now=$(setting "$pkg"); same "$now" "$orig";;
      overlay)
        config=${orig%%";"*}; old=${orig#*";"}
        overlay_put "$pkg" "$config"
        if [ "$(perf_config "$pkg")" != "$old" ]; then
          if [ -n "$old" ]; then
            sc=${old% *}; case $sc in -*) sc=disable;; esac
            cmd game set --mode 2 --downscale "$sc" --fps "${old#* }" "$pkg" >/dev/null 2>&1
          else cmd game reset --mode 2 "$pkg" >/dev/null 2>&1; fi
        fi
        now=$(perf_config "$pkg"); [ "$now" = "$old" ] && [ "$(overlay_get "$pkg")" = "$config" ];;
      *) false;;
    esac
    if [ $? = 0 ]; then forget "$key"; report APLICADO_CONFIRMADO "$type" "$pkg" "perfil NEON" "$orig" "$now"
    else report ERRO_REAL "$type" "$pkg" "?" "$orig" "$now" "continua salvo para nova tentativa"; fi
  done 3< "$STATE.list"
  rm -f "$STATE.list"
  [ -s "$STATE" ] || rm -f "$STATE"
}

background_layer() {
  pkg=$1
  before=$(appop "$pkg") || { report ERRO_REAL appops "$pkg" "?" ignore "?" "leitura falhou"; return; }
  if [ "$before" = ignore ]; then report JA_ESTAVA appops "$pkg" ignore ignore ignore
  else
    remember "appops|$pkg" "$before"
    cmd appops set "$pkg" $OP ignore >/dev/null 2>&1
    after=$(appop "$pkg")
    if [ "$after" = ignore ]; then report APLICADO_CONFIRMADO appops "$pkg" "$before" ignore "$after"
    else forget "appops|$pkg"; report ERRO_REAL appops "$pkg" "$before" ignore "$after"; fi
  fi
  before=$(bucket "$pkg")
  case $before in ''|*[!0-9]*) report SKIPPED_UNSUPPORTED standby "$pkg" "?" rare "?" "leitura indisponivel"; return;; esac
  if [ "$before" -ge 40 ]; then report JA_ESTAVA standby "$pkg" "$before" rare "$before"; return; fi
  remember "standby|$pkg" "$before"
  am set-standby-bucket "$pkg" rare >/dev/null 2>&1
  after=$(bucket "$pkg")
  if [ "$after" = 40 ]; then report APLICADO_CONFIRMADO standby "$pkg" "$before" rare "$after"
  else forget "standby|$pkg"; report SKIPPED_UNSUPPORTED standby "$pkg" "$before" rare "$after" "o sistema nao aceitou"; fi
}

overlay_layer() {
  old_config=$(overlay_get "$TARGET"); old_config=${old_config:-null}
  old=$(perf_config "$TARGET")
  want="fps=60 escala=$SCALE"
  if matches "$old" "$SCALE"; then report JA_ESTAVA game_overlay "$TARGET" "$old" "$want" "$old"; return; fi
  if [ "$SCALE" = disable ]; then mine="mode=2,fps=60"; else mine="mode=2,downscaleFactor=$SCALE,fps=60"; fi
  others=""
  if [ "$old_config" != null ]; then
    others=$(echo "$old_config" | tr ':' '\n' | grep -vE '(^|,)mode=2(,|$)' | tr '\n' ':'); others=${others%:}
  fi
  remember "overlay|$TARGET" "$old_config;$old"
  overlay_put "$TARGET" "$mine${others:+:$others}"
  now=$(perf_config "$TARGET")
  if ! matches "$now" "$SCALE"; then
    cmd game set --mode 2 --downscale "$SCALE" --fps 60 "$TARGET" >/dev/null 2>&1
    now=$(perf_config "$TARGET")
  fi
  if matches "$now" "$SCALE"; then report APLICADO_CONFIRMADO game_overlay "$TARGET" "${old:-sem ajuste}" "$want" "$now"
  else
    overlay_put "$TARGET" "$old_config"; forget "overlay|$TARGET"
    report SKIPPED_UNSUPPORTED game_overlay "$TARGET" "${old:-sem ajuste}" "$want" "${now:-sem ajuste}" "o firmware rejeitou"
  fi
}

mode_layer() {
  modes=$(cmd game list-modes "$TARGET" 2>/dev/null)
  before=$(mode_now "$TARGET")
  [ -n "$before" ] || { report SKIPPED_UNSUPPORTED game_mode "$TARGET" "?" performance "?" "Game Mode indisponivel"; return; }
  [ "$before" = performance ] && { report JA_ESTAVA game_mode "$TARGET" performance performance performance; return; }
  case "${modes#*available game modes:}" in *performance*) ;; *)
    report SKIPPED_UNSUPPORTED game_mode "$TARGET" "$before" performance "$before" "o jogo nao oferece o modo"; return;;
  esac
  remember "mode|$TARGET" "$before"
  cmd game mode performance "$TARGET" >/dev/null 2>&1
  after=$(mode_now "$TARGET")
  if [ "$after" = performance ]; then report APLICADO_CONFIRMADO game_mode "$TARGET" "$before" performance "$after"
  else forget "mode|$TARGET"; report SKIPPED_UNSUPPORTED game_mode "$TARGET" "$before" performance "$after"; fi
}

refresh_layer() {
  before=$(setting "$1")
  [ -n "$before" ] || { report ERRO_REAL "$1" sistema "?" 60.0 "?" "leitura falhou"; return; }
  same "$before" 60.0 && { report JA_ESTAVA "$1" sistema "$before" 60.0 "$before"; return; }
  remember "setting|$1" "$before"
  setting_put "$1" 60.0
  after=$(setting "$1")
  if same "$after" 60.0; then report APLICADO_CONFIRMADO "$1" sistema "$before" 60.0 "$after"
  else forget "setting|$1"; report ERRO_REAL "$1" sistema "$before" 60.0 "$after"; fi
}

brightness_layer() {
  before=$(setting screen_brightness_mode)
  [ "$before" = 0 ] && { report JA_ESTAVA brilho_automatico sistema 0 0 0; return; }
  case $before in ''|null) report SKIPPED_UNSUPPORTED brilho_automatico sistema "?" 0 "?"; return;; esac
  remember "setting|screen_brightness_mode" "$before"
  setting_put screen_brightness_mode 0
  after=$(setting screen_brightness_mode)
  if [ "$after" = 0 ]; then report APLICADO_CONFIRMADO brilho_automatico sistema "$before" 0 "$after"
  else forget "setting|screen_brightness_mode"; report NEEDS_PERMISSION brilho_automatico sistema "$before" 0 "$after"; fi
}

compile_layer() {
  status() { dumpsys package "$TARGET" | sed -n '/Dexopt state:/,$p' | sed -n 's/.*status=\([a-z-]*\).*/\1/p' | head -n 1; }
  before=$(status)
  out=$(cmd package compile -m speed-profile -f "$TARGET" 2>&1); code=$?
  after=$(status)
  case $out in *Success*) ;; *) code=1;; esac
  if [ $code != 0 ]; then report ERRO_REAL compilacao_art "$TARGET" "$before" speed-profile "$after" "$out"
  elif [ "$after" != speed-profile ]; then report SKIPPED_UNSUPPORTED compilacao_art "$TARGET" "$before" speed-profile "$after" "sem perfil de uso ainda"
  elif [ "$before" = "$after" ]; then report JA_ESTAVA compilacao_art "$TARGET" "$before" speed-profile "$after"
  else report APLICADO_CONFIRMADO compilacao_art "$TARGET" "$before" speed-profile "$after"; fi
}

summary() {
  echo
  echo "== RESUMO =="
  echo "APLICADO_CONFIRMADO: $N_OK"
  echo "JA_ESTAVA: $N_JA"
  echo "SKIPPED_UNSUPPORTED: $N_SKIP"
  echo "NEEDS_PERMISSION: $N_PERM"
  echo "ERRO_REAL: $N_ERR"
  echo
  echo "== TELEMETRIA (nao conta como intervencao) =="
  dump=$(dumpsys thermalservice 2>/dev/null)
  st=$(echo "$dump" | sed -n 's/^ *Thermal Status: *\([0-9]\).*/\1/p' | head -n 1)
  skin=$(echo "$dump" | sed -n '/Current temperatures from HAL/,/Current cooling/p' | sed -n 's/.*mValue=\([0-9.]*\),.*mName=skin,.*/\1/p' | head -n 1)
  echo "thermal status: ${st:-indisponivel}"
  echo "skin: ${skin:-indisponivel}"
  if [ "${st:-0}" -ge 3 ] || awk -v s="${skin:-0}" 'BEGIN { exit !(s >= 42) }'; then
    echo "THERMAL_THROTTLE_ACTIVE: o hardware esta cortando clock. Espere esfriar."
  fi
}

case $1 in
  --restore) echo "NEON G34 - RESTAURACAO"; do_restore; summary; [ $N_ERR = 0 ]; exit;;
  ''|-h|--help) echo "uso: sh neon_g34_optimize.sh <pacote> [escala 0.70-1.00] | --restore"; exit 1;;
esac

TARGET=$1
valid "$TARGET" || { echo "ERRO_REAL: pacote invalido" >&2; exit 1; }
installed "$TARGET" || { echo "ERRO_REAL: $TARGET nao esta instalado" >&2; exit 1; }
SCALE=${2:-1.00}
awk -v s="$SCALE" 'BEGIN { exit !(s ~ /^[0-9.]+$/ && s >= 0.7 && s <= 1.0) }' || { echo "ERRO_REAL: escala entre 0.70 e 1.00" >&2; exit 1; }
awk -v s="$SCALE" 'BEGIN { exit !(s >= 0.999) }' && SCALE=disable

echo "NEON G34 - OTIMIZACAO de $TARGET"
# Trocar de jogo: desfaz o perfil anterior primeiro.
if [ -f "$STATE" ] && grep -qE '^(mode|overlay)\|' "$STATE" && ! grep -qE "^(mode|overlay)\|$TARGET=" "$STATE"; then
  do_restore
fi
for app in $BG_APPS; do
  valid "$app" || continue
  [ "$app" = "$TARGET" ] && continue
  essential "$app" && continue
  installed "$app" || { report SKIPPED_UNSUPPORTED appops "$app" "-" ignore "-" "nao instalado"; continue; }
  background_layer "$app"
done
overlay_layer
mode_layer
refresh_layer peak_refresh_rate
refresh_layer min_refresh_rate
brightness_layer
compile_layer
summary
[ $N_ERR = 0 ]
