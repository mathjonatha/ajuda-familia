<p align="center"><img src="imagens/icone.png" width="112" alt="Ícone: um coração branco com uma cruz âmbar"></p>

<h1 align="center">Ajuda da Família</h1>

<p align="center">Veja, controle e <b>desenhe na tela do celular dos seus pais</b>, de longe,<br>sem código, sem procurar app e sem eles precisarem aceitar nada a cada vez.</p>

<p align="center">
<a href="../../releases/latest/download/AjudaDaFamilia-Windows.exe"><b>Baixar para Windows</b></a>
&nbsp;&nbsp;·&nbsp;&nbsp;
<a href="../../releases/latest/download/AjudaDaFamilia-celular-dos-pais.apk"><b>App do celular dos pais</b></a>
&nbsp;&nbsp;·&nbsp;&nbsp;
<a href="../../releases/latest/download/PainelDaFamilia-Android.apk"><b>App de quem ajuda</b></a>
&nbsp;&nbsp;·&nbsp;&nbsp;
<a href="../../releases/latest">Novidades da versão</a>
</p>

<p align="center"><img src="imagens/computador-ajuda.png" width="860" alt="Painel no Windows com a tela do celular da mãe aberta, uma seta e um círculo mostrando qual chave ligar"></p>

Explicar celular por telefone é difícil. Aplicativos de acesso remoto resolvem para quem sabe usar, mas pedem para achar o app, ditar um código e aceitar a conexão. Aqui, você prepara o aparelho uma vez e, depois, só ajuda.

## Para os pais: um botão

Eles tocam em **Pedir ajuda** e esperam. Durante a ajuda, uma moldura e uma etiqueta mostram que alguém está vendo a tela, e as setas e os círculos aparecem por cima dos outros apps.

<p align="center">
<img src="imagens/pais-inicio.png" width="270" alt="App dos pais: um botão verde enorme escrito Pedir ajuda">
&nbsp;&nbsp;&nbsp;&nbsp;
<img src="imagens/pais-ajuda.png" width="270" alt="Celular durante a ajuda, com seta, círculo e o texto Ligue esta chave">
</p>

## Para você: chega como uma ligação

O pedido aparece no computador, no celular e no tablet ao mesmo tempo, com som, mesmo com a tela apagada ou no silencioso. Quando você atende em um, os outros param de tocar. Sem internet, o pedido fica guardado e vai sozinho quando ela voltar. Se você não puder, toque em **Agora não**: eles veem o recado e não ficam esperando.

<p align="center"><img src="imagens/tablet-chamada.png" width="560" alt="Tablet com a tela inteira avisando que o celular precisa de ajuda">
&nbsp;&nbsp;
<img src="imagens/computador-aviso.png" width="290" alt="Cartão no canto do Windows com os botões Agora não e Ajudar"></p>

## Toda a família em um lugar

Bateria, internet e espaço livre de cada celular. Adicione, renomeie ou remova no computador, e o seu celular e o tablet mudam sozinhos.

<p align="center"><img src="imagens/computador-inicio.png" width="820" alt="Painel no Windows com a lista de celulares, a bateria, a internet e o espaço livre"></p>

<p align="center"><img src="imagens/computador-editar.png" width="820" alt="Janela Editar celular, com renomear, reconectar, atualizar, preparar e remover"></p>

## Ajude de onde estiver

No sofá ou na rua, o app do celular e do tablet faz quase tudo o que o computador faz.

<p align="center"><img src="imagens/tablet-ajuda.png" width="860" alt="App Painel da Família no tablet, com as ferramentas à esquerda e os atalhos à direita"></p>

## O que dá para fazer

| Função | Windows | Celular e tablet |
|---|:---:|:---:|
| Ver a tela ao vivo, com qualidade que se ajusta à internet | ✓ | ✓ |
| Tocar, arrastar, rolar e ampliar | ✓ | ✓ |
| Seta, círculo, quadro, caneta, alvo piscando, números e texto | ✓ | ✓ |
| Escrever nos campos, com acentos | ✓ | ✓ |
| Recado grande na tela deles | ✓ | ✓ |
| Conversar por voz, no viva-voz, durante a ajuda | ✓ | ✓ |
| Aviso de bateria baixa, memória cheia, permissão desligada ou celular sumido | ✓ | ✓ |
| Aviso quando instalam app de acesso remoto ou de fora da loja | ✓ | ✓ |
| Lista das últimas ajudas | ✓ | ✓ |
| Voltar, início, recentes, avisos, volume e acender a tela | ✓ | ✓ |
| Abrir um app deles pelo nome | ✓ | ✓ |
| Bateria e internet do celular deles | ✓ | ✓ |
| Ligar um celular novo por código QR | ✓ | ✓ |
| Preparar um celular novo pelo cabo | ✓ | |
| Renomear e remover celulares | ✓ | |
| Ponteiro que segue o mouse e desenhos que somem sozinhos | ✓ | |
| Digitar direto pelo teclado e colar texto | ✓ | |
| Tocar alto para achar o celular perdido | ✓ | |

## Como usar

O Ajuda da Família usa um servidor **seu**. Nenhum dado passa por servidor de terceiros, e quem baixa o programa não tem acesso a nada de outra família.

**1. Servidor, uma vez.** Em um servidor com Docker e um domínio apontado para ele, crie o arquivo `servidor/.env`:

```
AJUDA_TOKEN=uma-senha-longa-com-24-caracteres-ou-mais
AJUDA_DOMINIO=ajuda.seudominio.com
```

Depois, dentro da pasta `servidor`:

```
docker compose up -d --build
```

O certificado HTTPS é criado sozinho. As portas 80 e 443 precisam estar livres.

**2. No Windows 10 ou 11**
1. [Baixe o instalador](../../releases/latest/download/AjudaDaFamilia-Windows.exe) e abra.
2. O Windows pode mostrar um aviso, porque o programa não vem da loja. Clique em **Mais informações** e em **Executar assim mesmo**.
3. Em **Configurações**, informe seu nome, o endereço (`wss://ajuda.seudominio.com`) e a senha do servidor.

**3. No celular dos pais, pelo cabo (recomendado).** Ligue a depuração USB, conecte e use **Adicionar celular** › **Instalar e preparar**. O painel instala o app e libera as permissões. No fim, toque em **Permitir** no celular. Em Xiaomi, o app ainda pede duas chaves na tela da própria Xiaomi. O cabo não é mais necessário.

**Sem o cabo:** [baixe o app](../../releases/latest/download/AjudaDaFamilia-celular-dos-pais.apk) no celular deles, libere cada permissão, toque em **Ler código** e aponte para o QR em **Preparar o celular** › **Fazer sem cabo**. Do Android 14 em diante, o sistema pergunta "Iniciar agora?" a cada ajuda, e você toca nesse botão pelo painel. No Brasil, o Android também dificulta instalar apps de desenvolvedor não verificado ([como funciona](https://developer.android.com/developer-verification/guides/faq)).

**4. No seu celular ou tablet**, [baixe o Painel da Família](../../releases/latest/download/PainelDaFamilia-Android.apk), toque em **Ler código** e aponte para o QR em **Configurações** › **Ajudar também pelo meu celular**. Toque em **Tocar como uma ligação** para o pedido ocupar a tela inteira. Em Xiaomi, Huawei e parecidos, ligue também o início automático quando o app avisar: sem ele, o sistema pode fechar o Painel e o pedido não toca.

**5. Crie a senha da família**, no Windows, em **Configurações**, e anote em lugar seguro. Ela recupera os celulares se o computador for formatado.

Para atualizar, baixe a versão nova e instale por cima. Nada se perde. Atualize os três programas: com um deles antigo, a conversa e os avisos não aparecem. Quem já tinha o servidor precisa baixar a pasta `servidor` de novo e repetir o `docker compose up -d --build`, para a senha da família funcionar.

## Segurança

- **Cifrado de ponta a ponta** (AES-256-GCM). A chave nasce no aparelho de quem ajuda, e o servidor só repassa dados que não consegue ler.
- **Convite falso não entra.** Celular já ligado a uma família recusa qualquer outro. Trocar ou desligar, só pela engrenagem, com duas confirmações.
- **Nada escondido.** Sempre que alguém vê a tela, aparecem a moldura, a etiqueta e uma notificação com Encerrar.
- **A conversa tem chave própria**, sorteada na hora e descartada no fim. O microfone só liga durante a ajuda, com bipe, e a etiqueta passa a dizer que alguém está ouvindo.
- **Ajuda esquecida encerra sozinha** depois de 10 minutos sem uso.
- **Golpe do acesso remoto:** se alguém os convencer a instalar um app desses, eles e você são avisados.
- **O app de quem ajuda abre com a digital ou a senha do aparelho**, e a tela dos pais não aparece em capturas.
- **O painel do Windows abre com a senha, o PIN ou a digital do Windows** e volta a trancar quando a janela é fechada.
- **Senha da família:** recupera os celulares numa instalação nova, entra em outro aparelho e é pedida para apagar um celular. A cópia fica cifrada no servidor, que não consegue abri-la.
- As chaves ficam cifradas pela conta do Windows e pelo cofre do Android. Bloqueie o computador ao sair (Win + L).

Os códigos QR dão acesso aos celulares da família. Mostre só para os seus aparelhos e não mande foto deles.

## Bom saber

- Feito para o **Android 7** ou mais novo. Testado em Xiaomi com Android 14, Motorola com Android 15 e Galaxy Tab com Android 16.
- Apps de banco e telas de senha podem aparecer pretos: é proteção do próprio app.
- Com o celular bloqueado por senha, alguém precisa desbloquear. Depois de reiniciar, também.
- Use só em aparelhos da sua família, com o conhecimento de quem usa o celular.
- É um projeto pessoal e gratuito.

## Compilar

| Pasta | O que é |
|---|---|
| `celular/app` | app dos pais, em Kotlin |
| `celular/painel` | app de quem ajuda, em Kotlin |
| `celular/comum` | o que os dois apps têm em comum |
| `painel` | programa do Windows, em Rust e Tauri 2 |
| `servidor` | servidor de encontro, em Rust |

**Apps Android** (JDK 21 e Android SDK), dentro de `celular`:

```
./gradlew :app:assembleDebug :painel:assembleDebug
```

**Windows** (Rust e pnpm): copie o APK dos pais para `painel/src-tauri/recursos/ajuda-da-familia.apk` e o `adb.exe` com as DLLs do Android SDK para `painel/src-tauri/recursos/adb`. Depois, dentro de `painel`:

```
pnpm dlx @tauri-apps/cli@2 build --no-sign
```

## Créditos

- Leitura e criação dos códigos QR nos celulares: [ZXing](https://github.com/zxing/zxing), Apache-2.0.
- Programa do Windows feito com [Tauri](https://github.com/tauri-apps/tauri), MIT ou Apache-2.0.
- O instalador do Windows leva o `adb`, do [Android SDK Platform-Tools](https://developer.android.com/tools/releases/platform-tools).
- Projetos que mostraram o caminho: [scrcpy](https://github.com/Genymobile/scrcpy), [RustDesk](https://github.com/rustdesk/rustdesk), [droidVNC-NG](https://github.com/bk138/droidVNC-NG) e [ScreenStream](https://github.com/dkrivoruchko/ScreenStream).
- Código sob a licença [GPL-3.0](LICENSE).
