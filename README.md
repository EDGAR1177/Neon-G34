# NEON G34 3.1-fase1 (projeto NEON X)

Aplicativo para Moto G34 5G com Android 15 e Shizuku, sem root. O modo principal é **Estabilidade Gamer**.

## O que o modo realmente faz

Quando um jogo reconhecido está em primeiro plano, o NEON aplica somente estas ações:

| Ação | Condição | Verificação |
|---|---|---|
| Fixar a tela em 60 Hz durante jogos reconhecidos | Durante a sessão; lê e salva os valores peak/min anteriores | Confirma a leitura e restaura os valores ao sair |
| Tentar limitar cada jogo reconhecido a 60 FPS pelo Game Mode do Android | Somente se o Android oferecer modo custom e não houver intervenção/configuração anterior que precise ser preservada | Lê novamente o modo custom e o FPS informado pelo Android; se não houver suporte, não altera o jogo |
| Restringir execução em segundo plano dos apps selecionados | Durante a sessão de jogo | Lê novamente o AppOp aplicado |
| Não Perturbe | Somente se o usuário ativar essa opção | Lê novamente o estado do sistema |
| Restaurar os valores anteriores | Ao sair do jogo, desativar o modo ou encerrar a sessão monitorada | Remove o override criado pelo NEON e restaura o modo anterior; restaura também os AppOps |

A tela fica limitada a 60 Hz durante a sessão de jogo, sem reduzir resolução ou qualidade gráfica; ao sair, o NEON restaura os valores anteriores de peak/min refresh rate. Isso reduz o trabalho de atualização da tela em relação a 120 Hz, mas não garante menor temperatura nem melhora de FPS do jogo. Durante a sessão, o NEON também revalida os ajustes a cada três minutos: se o Android os redefinir para o valor original, tenta reaplicar; se detectar uma alteração externa para outro valor, preserva essa alteração e marca conflito.\n\nO NEON não altera a faixa de espera (standby bucket), não encerra processos em cache e não compacta memória. A RAM continua sob gerenciamento do Android.

### Proteção térmica adaptativa por jogo

Durante uma sessão de qualquer jogo em que o Game Mode personalizado tenha sido aplicado pelo NEON, se o Android informar estado térmico **severo ou pior**, a bateria atingir **41,5 °C**, ou a folga térmica preditiva chegar a **1,0**, o NEON tenta mudar o limite de 60 para **45 FPS**, sem alterar resolução ou aplicar desfoque. Para voltar a 60 FPS, exige três verificações consecutivas com estado térmico leve ou normal, bateria abaixo de 39 °C e folga térmica abaixo de 0,5 (ou indisponível). A mudança só ocorre se o limite Game Mode do NEON estiver aplicado e puder ser atualizado com segurança; caso contrário, o ajuste existente é mantido. O objetivo é reduzir a carga gráfica nos momentos de maior calor, não garantir temperatura menor nem 60 FPS constantes. O limite de 45 FPS pode ser perceptível durante a sessão.

Quando disponível, o limite de 60 FPS não reduz a resolução nem aplica desfoque. Ele pode reduzir trabalho gráfico se o jogo tentaria ultrapassar 60 FPS; não aumenta o FPS e não garante redução de temperatura ou travamentos. Se o Android já tiver uma intervenção personalizada para o jogo, o NEON não a sobrescreve.
 
O bloqueio em segundo plano pode reduzir atividade de apps selecionados, mas também pode pausar música, downloads, sincronização ou atrasar notificações. Ele não encerra processos que já estão rodando e não libera RAM diretamente. Não selecione apps dos quais você depende durante o jogo.

## Como configurar

1. Instale e inicie o Shizuku. Após reiniciar o celular, pode ser necessário iniciá-lo novamente.
2. Abra o NEON e toque em **ATIVAR ESTABILIDADE GAMER**.
3. Autorize o NEON no Shizuku e conceda o Acesso de uso solicitado pelo Android.
4. A lista de aplicativos que podem ser restringidos é opcional. Você pode deixá-la vazia; isso não impede a detecção automática dos jogos. Se escolher apps, somente eles serão limitados durante a sessão.
5. Abra um jogo reconhecido. Para jogos não identificados automaticamente, use **Adicionar jogo não reconhecido**.

Para encerrar, desative **Estabilidade Gamer**. Use **Restaurar modificações** antes de desinstalar o app ou limpar seus dados. Se o Shizuku parar, a restauração pode ficar pendente até que ele seja iniciado novamente.

## Auditoria Android 14/15+

O diagnóstico consulta, sem alterar, os valores reportados para `max_phantom_processes` e `settings_enable_monitor_phantom_procs`, além dos tamanhos atuais dos buffers com `logcat -g`. Esses dados servem para identificar configurações do firmware; o NEON não desativa o Phantom Process Killer, não aumenta seu limite para um valor extremo e não encerra o `logd`. Essas ações podem enfraquecer a proteção do sistema, aumentar consumo ou remover registros úteis, sem evidência de que melhorem a fluidez do jogo.

O diagnóstico também lista os modos Game Mode disponibilizados para o jogo. O modo `performance` só será considerado se o firmware o anunciar, mas não será forçado junto do perfil custom de FPS: isso pode substituir ou conflitar com o limite personalizado. A disponibilidade do modo não prova que o Android migre o jogo para núcleos específicos, nem garante aumento de desempenho.

## Segurança e limites

- O NEON salva o valor original antes de tentar alterar uma configuração.
- Depois de aplicar, relê o estado para verificar se o Android aceitou a mudança.
- Se detectar que outro componente alterou o mesmo valor, evita sobrescrevê-lo automaticamente.
- Teclado, telefone, SMS, tela inicial, relógio, Shizuku, o próprio NEON e jogos são excluídos da seleção de apps limitáveis.
- Não há controle direto e suportado de frequência de CPU/GPU sem permissões do fabricante/root. O limite por jogo usa a intervenção Game Mode do Android; depende do suporte do firmware e do jogo. Jogos sem modo custom disponível permanecem sem essa alteração.
- O app não promete aumento de FPS, redução de temperatura ou estabilidade garantida. Esses resultados precisam ser avaliados no próprio Moto G34 em uso real.
- A leitura de FPS baseada no SurfaceFlinger é aproximada e serve como observação, não como prova isolada de desempenho.
- O diagnóstico registra dados da sessão; ele não significa, por si só, que houve melhoria.

## Testes

- Testes unitários: `app/src/test`.
- Teste automatizado: `tools/e2e.py`, executado em um emulador Android 15 com Shizuku e um jogo de teste.
- O emulador valida o fluxo do aplicativo, mas não substitui a verificação no Moto G34 físico.

## Gerar o APK

Cada envio válido gera o artefato `NeonG34-apk` na aba Actions do GitHub. `app/debug.keystore` é uma chave de teste para uso pessoal, não uma chave de distribuição pública.

Versão anterior para recuperação: branch `estavel-2.0`.

## Versão 3.2

- Segundo plano: apps de usuário usados nos últimos 7 dias. Apps do sistema ficam de fora, e
  WhatsApp, Telegram, Discord, Spotify e outros de conversa e música começam protegidos
  (botão "Escolher apps que nunca são limitados").
- O modo de desempenho fixo sai quando o aparelho esquenta.
- O teste no emulador só roda com `[e2e]` na mensagem do commit ou manualmente.

## Versão 3.3

- Visual NEON X: raio no círculo com contagem na ativação.
- Corrigido o limite de 60 FPS, que nunca era aplicado: o app esperava um formato de resposta do
  `cmd game` diferente do que o Android 15 usa.
- A redução para 45 FPS no aquecimento é testada no emulador com o estado térmico simulado.
- O modo de desempenho fixo fica "não suportado": o Android 15 emulado aceita o comando, mas não
  informa o estado, então o app não liga o que não consegue conferir.

## Versão 3.4

- Um botão principal; as demais funções ficam em "Mais opções".
- Jogos que já têm ajuste de fábrica (ex.: resolução reduzida) passam a usar o modo personalizado com
  60/45 FPS e resolução cheia durante o jogo. Ao sair, o modo anterior volta. Nada é apagado.
- Bancos, pagamentos, autenticadores e VPN nunca são limitados.
- FPS real e travamentos voltam a ser medidos e aparecem no relatório.
- O relatório mostra a sessão aberta, e não a anterior.
- Aviso de celular quente.
