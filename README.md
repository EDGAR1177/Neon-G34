# Neon G34 (G34 Optimizer) 1.0-beta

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
