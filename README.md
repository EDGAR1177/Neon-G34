# Neon G34 (G34 Optimizer) 1.2-beta

Para Moto G34 5G, com Shizuku. Nao altera resolucao, DPI, escala, taxa de atualizacao nem CPU/GPU.

## Perfis

| Perfil | Apps escolhidos | Modo do jogo | Leitura do monitor |
| --- | --- | --- | --- |
| Economia | limitados em segundo plano | battery, se o jogo oferecer | 60 s |
| Equilibrado | limitados em segundo plano | o original | 30 s |
| Extreme | limitados em segundo plano | performance, se o jogo oferecer | 20 s |

O app so altera o que conseguiu ler antes, confere o resultado e guarda o valor original.
Toque em "Restaurar modificacoes" ANTES de desinstalar ou limpar os dados.

## Gerar o APK

Cada envio para o GitHub roda os testes e gera o artefato NeonG34-apk na aba Actions.
`app/debug.keystore` e uma chave de teste, so para uso pessoal; nao publique em loja com ela.

## Limites

- Nao aplica o perfil sozinho quando o jogo abre.
- Nao mede FPS.
- O Android pode interromper o servico.

## 1.2-beta

- Aplicar o perfil ao abrir o jogo e restaurar ao sair (exige acesso de uso e o serviço ativo).
- Calor severo desfaz o modo performance.
- Economia também adia tarefas dos apps escolhidos; Extreme encerra os processos em cache deles.
- Game Mode do Android é opcional e começa desligado.
- Registro por partida: RAM, temperatura, estado térmico, ajustes, falhas e FPS aproximado.
- Comparação com x sem otimização: só conclui com 2 partidas semelhantes de cada, com 5 minutos ou mais.

Testado: lógica (testes em `app/src/test`) e compilação. Não testado no aparelho: comandos via Shizuku,
leitura de quadros do SurfaceFlinger, aplicação automática e proteção térmica.

## 1.3-beta

- Cada perfil age sobre os apps escolhidos (sugeridos na primeira vez): segundo plano bloqueado e
  faixa de espera (30 no Equilibrado, 40 em Economia e Extreme).
- Equilibrado libera a memória em cache uma vez; Extreme repete no jogo quando a RAM aperta. Conferido por
  contagem de processos.
- "Ao abrir o jogo" direto no botão do perfil.
- Diagnóstico da última sessão com conclusão automática. Comparação entre partidas removida.

Sem interface suportada para CPU/GPU sem root: não implementado.

## 2.0-beta: motor de otimização

| Ação | Economia | Equilibrado | Extreme |
|---|---|---|---|
| Faixa de espera (pedida) | 40 | 30 | 40 |
| Bloquear segundo plano | sim | sim | sim |
| Bloquear wake lock | sim | não | sim |
| Bloquear início em segundo plano | não | não | sim |
| Encerrar cache e compactar memória | não | sim | sim, repete |
| Opcionais | Game Mode | Não perturbe | Game Mode, Não perturbe, fechar totalmente |

`tools/probe.sh` roda o motor como usuário shell num Android 15 emulado (workflow "Testar comandos no Android 15").
Isso não substitui o teste no Moto G34. Fora de alcance sem root: CPU/GPU e baixa latência do Wi-Fi.
