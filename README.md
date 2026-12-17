# CloudTube

App pessoal para assistir YouTube no celular e na Android TV, sem login e sem anúncios.
Usa o [NewPipeExtractor](https://github.com/TeamNewPipe/NewPipeExtractor) (GPL-3.0) e partes do NewPipe (geração de poToken e data source do player).

## Como gerar o APK
1. Envie esta pasta para um repositório no GitHub.
2. A aba **Actions** roda sozinha o workflow "Gerar APK".
3. Quando terminar, o arquivo `CloudTube.apk` aparece na aba **Releases**.

## Se o YouTube parar de funcionar
Troque a versão do extrator em `app/build.gradle.kts`
(`com.github.TeamNewPipe:NewPipeExtractor:v0.26.5`) pela mais recente em
https://github.com/TeamNewPipe/NewPipeExtractor/releases e faça um novo push.

Licença: GPL-3.0.
