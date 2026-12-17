# Minha TV

Tudo o que foi mudado na TV de casa (TCL Smart TV Pro, aparelho G09, Google TV com Android 12), para
refazer do zero ou deixar outra TV igual.

## Instalar

**Na TV**
1. Configurações → Sistema → Sobre → aperte OK 7 vezes em "Versão do Android TV OS".
2. Em Sistema → Opções do desenvolvedor, ligue **Depuração USB**.
3. Anote o IP da TV em Configurações → Rede e Internet.

**No PC** (Windows, com [Python 3](https://www.python.org/downloads/), no mesmo Wi-Fi da TV)

```powershell
powershell -ExecutionPolicy Bypass -File .\instalar.ps1 -Tv 192.168.1.50
```

Troque o IP pelo da sua TV e aceite o aviso de depuração que aparece nela.

**No fim**
1. Instale os apps da lista abaixo pela Play Store.
2. Abra **Fotos na TV** e escolha as fotos, pelo celular ou pelo Google Fotos.
3. Abra **Minhas Fotos** e entre na sua conta do Google. O login é separado do Fotos na TV.
4. Desligue a depuração USB e reinicie a TV.

Para só comparar uma TV com este pacote, sem mudar nada, acrescente `-Conferir`.
Para voltar a TV ao que era, use `desfazer.ps1 -Tv <ip>` no mesmo PC da instalação.

## O que o pacote aplica

| O quê | Como fica | Onde mudar |
|---|---|---|
| Launcher | CleanYourTV 3.4, sem mudança no código | `apks/`, código em `launcher/` |
| Limpeza | 32 apps desligados, mais a tela inicial do Google | `tv/debloat.txt` |
| Ícones | 6 por linha | `columns` em `tv/tema/config.json` |
| Barra principal | Netflix, HBO Max, Crunchyroll, Saimo TV, YouTube, Fotos na TV | `dock_apps` |
| Segurar OK no ícone | Menu com "Mover" | `tile_menu` |
| Botões do controle | Netflix, YouTube, Prime Video e Globoplay | `app_keys` |
| Volume | Continua subindo ao segurar o botão | `consume_volume_keys` |
| Wallpaper | A última foto baixada. Com "Voltar a trocar as fotos", na galeria, muda a cada 30 minutos | `wallpaper_rotation_minutes` |
| Protetor de tela | Relógio do launcher | `instalar.ps1` |
| Anúncios | DNS privado do AdGuard | `-SemDns` desliga |
| Fotos na TV | App próprio: fotos do celular ou do Google Fotos viram wallpaper | `app-fotos/` |
| Minhas Fotos | App próprio: o Google Fotos na TV, com as fotos em tela cheia | `app-minhas-fotos/` |
| Cantinho Bíblico | App próprio, versão 0.5 | `apks/` (só o instalador, sem o código) |

## O que é feito à mão

- **Apps da Play Store:** Netflix, HBO Max, Crunchyroll, YouTube, Prime Video, Brasil Paralelo, Globoplay,
  Disney+, Downloader, Send Files to TV, X-plore.
- **Saimo TV:** não veio da Play Store; instale como da primeira vez.
- **Ordem dos outros ícones:** segure OK → Mover. Na TV de casa, depois da barra principal:
  1. Prime Video, Brasil Paralelo, Globoplay, Cantinho Bíblico, Disney+, Downloader
  2. Media Player, Play Filmes, Play Games, Play Store, Quick panel, TV
  3. Configurações, Send Files to TV, X-plore
- **Logins e fotos:** contas, senhas e fotos não ficam neste repositório.

## Outra TV

- **Outra TCL G09:** é só rodar o instalador.
- **Outro modelo:** o instalador para antes de mudar qualquer coisa, porque desligar o app errado pode
  estragar a TV. Pegue a lista do seu modelo em
  [cleanyourtv/examples](https://github.com/Gathin23/cleanyourtv/tree/main/examples), salve em `tv/` e rode
  com `-Lista tv\nome-da-lista.txt`. Os códigos de `app_keys` são do controle da TCL; em outra marca, apague-os.

## Mudar e recompilar

`app-fotos/`, `app-minhas-fotos/` e `launcher/` são projetos Android (JDK 17 e SDK 34). Em cada pasta, rode
`.\gradlew.bat assembleRelease` e copie o APK para `apks/`. Os APKs daqui foram assinados com a chave de
depuração do PC original. Compilando em outro PC, a TV só aceita depois de desinstalar a versão anterior.

O Fotos na TV recebe a permissão `WRITE_SECURE_SETTINGS`, que é ampla (permite mudar ajustes do sistema).
Sem ela, o launcher não aceita fotos de outro app.

## Créditos

O launcher e as ferramentas (`launcher/`, `tools/`, `docs/`) são do
[CleanYourTV](https://github.com/Gathin23/cleanyourtv), commit `977232f7`, licença MIT (`LICENSE`).
