# Neon G34 0.7 (diagnostico)

Esta versao NAO altera nenhuma configuracao. Ela tem a tela, a verificacao do Shizuku,
o servico com monitor termico e um diagnostico somente leitura.
O codigo ainda nao foi compilado nem testado.

## Gerar o APK

Opcao 1, GitHub (nao precisa instalar Android Studio):
1. Crie um repositorio e envie o CONTEUDO desta pasta, incluindo a pasta oculta `.github`.
2. Abra a aba Actions e espere "Gerar APK" terminar.
3. Baixe o artefato G34Optimizer-apk e extraia o `app-debug.apk`.

Opcao 2: abra a pasta no Android Studio e use Build > Build APK.

## Instalar e testar

1. Instale o Shizuku e inicie o servico dele (depuracao sem fio).
2. Instale o APK, permitindo a instalacao de fontes desconhecidas.
3. Toque em "Autorizar Shizuku".
4. Toque em "Iniciar servico", feche a tela e confira a notificacao.
5. Informe o pacote de um jogo (esta no endereco da pagina dele na Play Store, depois de `id=`).
6. Toque em "Fazer diagnostico" e "Copiar resultado".

## Voltar atras

Basta desinstalar. Como nada e alterado, nao ha o que restaurar.
