# NEON G34 4.0

Otimizador por jogo para o Moto G34 5G (Android 15), sem root, via Shizuku. Escrito em Kotlin.

## Como usar

1. Antes de atualizar da versão 3.x: no app antigo, desative e toque em "Restaurar modificações".
2. Instale o APK, inicie o Shizuku e abra o app.
3. Escolha o jogo, toque em **Otimizar Agora** e abra o jogo.
4. Ao terminar de jogar, toque em **Restaurar Padrão**. Nada é desfeito sozinho.

"Checar Permissões" libera o ajuste de brilho. Pelo computador:
`adb shell appops set com.g34.optimizer WRITE_SETTINGS allow`
(`pm grant` não funciona para essa permissão).

## O que ele muda

| Camada | O que faz |
|---|---|
| Segundo plano | `RUN_ANY_IN_BACKGROUND ignore` e faixa `rare` nos apps escolhidos |
| Jogo | `game_overlay` (60 FPS, escala 0.70 a 1.00) e modo performance |
| Tela | 60 Hz |
| Brilho | desliga o brilho automático |
| ART | `cmd package compile -m speed-profile -f` |

A escala padrão é 1.00 (resolução original). Abaixo disso o jogo fica menos nítido.
O relatório lê antes, escreve e lê de novo; só conta o que a leitura confirma.
Ele não mede FPS e não garante menos travamentos ou calor.

## Script

```
adb push scripts/neon_g34_optimize.sh /data/local/tmp/
adb shell sh /data/local/tmp/neon_g34_optimize.sh com.pacote.do.jogo 1.00
adb shell sh /data/local/tmp/neon_g34_optimize.sh --restore
```

A versão anterior (detecção automática e proteção térmica) continua no branch `neonx-fase1`.
