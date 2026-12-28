# Neon G34 3.1-fase1 (projeto NEON X, fase 1)

Para Moto G34 5G com Android 15 e Shizuku, sem root. Um único modo: **Estabilidade Gamer**.
Não altera resolução, DPI, escala, taxa de atualização, CPU nem GPU.

## Como usar

1. Instale o Shizuku e toque em **Iniciar** (precisa repetir depois de reiniciar o celular).
2. No Neon G34, toque em **ATIVAR ESTABILIDADE GAMER**.
3. Autorize no Shizuku, permita o **Acesso de uso** e escolha os apps que podem ser limitados.
4. Abra o jogo. Nada é alterado fora do jogo; ao sair, o que mudou é restaurado.

Antes de desinstalar ou limpar os dados, toque em **Restaurar modificações**.

## O que acontece com o jogo aberto

| Operação | Quando | Como é conferida |
|---|---|---|
| Faixa de espera 30 nos apps escolhidos | sempre | relendo a faixa |
| Bloquear segundo plano dos apps escolhidos | sempre | relendo o ajuste |
| Não perturbe | se você ligar | relendo o estado |
| Encerrar processos em cache | só com pressão real de memória | contando processos |
| Compactar memória do que continuar aberto | idem, sem aquecimento severo | RAM antes e depois |

Pressão real de memória: aviso de pouca memória do Android, ou PSI do kernel (`/proc/pressure/memory`,
"some avg10") a partir de 7%. A RAM livre sozinha não dispara nada. É conferida quando o jogo abre.
No Android 15 emulado o PSI é negado ao shell; aí vale só o aviso do Android.

Estados de cada operação: CONFIRMADA, PENDENTE, FALHOU ou NÃO SUPORTADA.

Teclado, telefone, SMS, tela inicial, relógio, o Shizuku e os jogos nunca são limitados.
Apps limitados podem parar música e downloads em segundo plano e atrasar notificações.
Não escolha o app que você usa para ouvir música ou receber mensagens.

## Testes

- Lógica: `app/src/test`, roda em todo envio junto com a geração do APK.
- App completo: `tools/e2e.py` (workflow "Testar o app no Android 15") usa um Android 15 emulado,
  o Shizuku oficial e um jogo de teste, tocando nos botões. **Não substitui o teste no Moto G34.**

## Limites

- Sem interface suportada para CPU/GPU sem root; baixa latência do Wi-Fi é só para root.
- O app não compara com e sem otimização: não prova ganho de FPS nem de temperatura.
- O FPS vem do contador do Android (SurfaceFlinger) e é aproximado.
- Jogo que não se declara como jogo precisa ser marcado em "Adicionar jogo não reconhecido".
- O Android pode encerrar o serviço; ao abrir o app, o que sobrou é restaurado.

## Gerar o APK

Cada envio gera o artefato NeonG34-apk na aba Actions. `app/debug.keystore` é uma chave de teste,
só para uso pessoal. Versão anterior para recuperação: branch `estavel-2.0`.
