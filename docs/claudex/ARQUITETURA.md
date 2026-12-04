# ClauDEX: arquitetura

Como funciona e **por que cada escolha**. Cada "medido" abaixo foi visto num SM-A055M (One UI, Android
15, 720×1600, 300 dpi); vale como ponto de partida, não como verdade para outro aparelho.

## 1. As três fontes de poder

| Fonte | O que dá | Limite |
|---|---|---|
| **Serviço de acessibilidade** (`DockService`, em `services/PerfectServer.kt`) | eventos de janela/foco, a lista de janelas na tela, clicar em nós de outros apps (a pílula da janela) | não vê tarefas; os retângulos vêm **recortados pela tela** e arredondados (±6 px); `w.root` é nulo logo após um lançamento |
| **Shizuku** (shell, uid 2000) | `am stack list` (todas as tarefas, com modo e limites), `am task resize`, `am stack remove`, `am start --windowingMode`, `settings put global`, `svc`, `cmd wifi`/`bluetooth_manager` | **morre a cada reinício do adbd** (§6); cada `am` custa ~100 ms (abre uma JVM) |
| **App comum** | `ActivityOptions` com limites de lançamento, `moveTaskToFront`, sobreposições, notificações | `getRunningTasks` só vê o próprio app; sem `SET_ORIENTATION` |

Regra: **acessibilidade para ver e tocar, Shizuku para mover e saber a verdade das tarefas.**

## 2. Mapa dos arquivos

| Arquivo | Papel |
|---|---|
| `services/PerfectServer.kt` | ~7000 linhas, herdado do upstream: `DockService` (barra, gestos, lançamento, encaixe, alternador, orientação) e `NotificationService` |
| `utils/WindowPlanner.kt` | geometria pura do modo Automático: `plan`, `largestFreeRect`, `fitOrientation` (só para limites de lançamento) |
| `utils/WindowSnapper.kt` | zonas de encaixe por arraste e o `tile` (lado a lado) pelo piso de 220 dp |
| `utils/CaptionControl.kt` | aciona os botões da pílula da janela (Maximizar/Minimizar) por acessibilidade |
| `utils/ShizukoManager.kt` | vínculo e morte do Shizuku, `grantAll` (chaves de freeform, permissões) |
| `utils/ShizukuNotice.kt` | notificação contínua enquanto o Shizuku está fora |
| `utils/EventJournal.kt` | diário persistente `Android/data/<pkg>/files/claudex-eventos.log` (256 KB, rotação) |
| `panels/QuickPanel.kt` | painel rápido (níveis, conexões, pareados) |
| `panels/SideRail.kt` | trilho lateral do retrato |
| `server/PcModeTool.kt`, `utils/PcMode.kt`, `utils/DesktopMode.kt` | o Modo PC da ROM como motor de janelas (§9) |
| `adapters/DockAppAdapter.kt`, `SwitcherAdapter.kt` | ícones da barra (selo, marca de aberto, arrastar para cima) e o alternador |

Código novo vai **em arquivo próprio**; o `PerfectServer.kt` só recebe a ligação.

## 3. Janelas: o ciclo completo

```
            toque no favorito fechado
                       │
                       ▼
   plan(área livre, janelas na tela) ──► limites de lançamento (9:16 se o app trava retrato)
                       │
                       ▼
   fitToPlan (900 ms depois): lê a tarefa REAL no am stack list e a leva ao retângulo inteiro
                       │
     ┌─────────────────┴──────────────────┐
     ▼                                    ▼
 JANELA ──arrastar ícone p/ cima──►  TELA CHEIA
        ◄─favorito / expandir / lado a lado─┘
```

- **O limite de lançamento é só um pedido.** Tarefa que já existe o ignora, e app travado em retrato troca
  largura e altura (medido: 1510×665 virou 665×1510). **Redimensionar a tarefa viva depois é respeitado ao
  pixel**, inclusive em formato largo para app só-retrato (o PoGO a 840×665 desenha bem). Por isso o 9:16
  vale só no lançamento, e o resto dá o retângulo inteiro.
- **Tela cheia → janela**: relançar o app com opções de janela converte a mesma tarefa, se o app reaproveita
  a instância (`singleTask`, padrão: PoGO, Waze). `singleInstancePerTask` (Chrome) abre uma **segunda**
  tarefa; nesse caso só traz para a frente (`relaunchMakesNewTask`).
- **Janela → tela cheia**: `am start --windowingMode 1` é ignorado. O botão **Maximizar** da pílula da One
  UI (`com.android.systemui:id/caption_handle` → `maximize_window`) faz isso, e o ClauDEX o aciona por
  acessibilidade (precisa de `flagReportViewIds`). Onde os ids não existem, só preenche a área.
- **Piso do topo**: o gerenciador empurra janelas para baixo de um topo mínimo (55 px medido) que nenhum
  inset informa. O piso é **aprendido** só de um deslocamento vertical puro (mesma esquerda e direita);
  aprender de um redimensionamento que não pegou já ensinou 83 por engano.
- **Piso de tamanho**: 220 dp (412 px), do próprio freeform. Quartos só existem se metade da altura couber.

## 4. Área útil

`smartAvailableArea()` = tela − **insets reservados** de status e navegação (`getInsetsIgnoringVisibility`;
os visíveis mentem, porque a área de trabalho é imersiva e as barras voltam quando o app abre) − piso
aprendido − a barra, **só se fixada**. A barra sob demanda não reserva nada: ela some quando há janela.

A barra repousa **sobre o inset inferior da navegação** (`placeDockAboveNav`). No celular em paisagem esse
inset é 0 (a barra de navegação fica ao lado); num tablet costuma estar embaixo nas duas orientações.

## 5. Orientação, barras e trilho

- A **área de trabalho** pede paisagem (`LauncherActivity.requestedOrientation`). A janela sobreposta da
  barra **não pede orientação**: quando pedia, chamar a barra sobre um app em tela cheia retrato girava a
  tela e esconder girava de volta (8 giros em 17 s, medido).
- **1,5 s de silêncio depois de um giro**: o novo layout move cada janela 1 px, e isso parecia um arraste.
- **Retrato** (a barra cobria Voltar/Recentes): a barra e a alça somem, e o trilho da direita assume.
- **Encaixe por arraste**: a borda só conta se o dedo **viajou** até ela (48 dp). A One UI toma todas as
  bordas (cima/baixo = tela dividida, lados = "stash"); o ClauDEX só age se a tarefa continuar livre e não
  guardada (`mode=freeform`, `mFreeformStashMode=0`).

## 6. Shizuku: o ponto fraco, medido

- O `shizuku_server` vive no **cgroup do adbd** (`/proc/<pid>/cgroup` = `0::/uid_0/pid_<adbd>`),
  `oom_score_adj -1000`. A memória nunca o mata, mas **todo reinício do adbd mata**: `adb tcpip`, ligar o
  cabo no PC (a função USB muda), mexer em Depuração USB ou sem fio.
- **Nada o religa até o próximo boot.** De 05/10 a 20/10, ele esteve disponível em **43% do tempo de uso**.
  As mortes caem quase sempre entre 14h30 e 16h, quando o cabo é ligado.
- Hoje: notificação contínua enquanto está fora (também 30 s depois da barra subir sem ele). O toque abre o
  Shizuku, e o Iniciar dele religa pela depuração sem fio.
- Religar pelo PC: `adb shell '$(ls $(dirname $(pm path moe.shizuku.privileged.api | sed "s/package://"))/lib/*/libshizuku.so)'`.

## 7. Custo

| Medida | Valor |
|---|---|
| CPU em repouso | 0 a 0,05% de um núcleo; arrastando janelas, ~1% |
| Memória | PSS 100-120 MB (gráficos ~25 MB de cache do HWUI; só a barra tem superfície alocada) |
| Uma semana | processo vivo 5 dias seguidos, 4 min de CPU; 0 crashes em 3 semanas |
| Mortes | LOW_MEMORY com adj 0 quando PoGO + Chrome + WhatsApp apertam os 3,7 GB do A05; volta sozinho |
| Lado a lado | 0,12 s entre janelas (era 1,5 s com a cadeia de fallbacks) |

Armadilhas que já custaram caro, todas com correção no código:
- **Janela invisível que come toque**: view `VISIBLE` com alpha 0, sem `NOT_TOUCHABLE`.
- **Histórico de 24 h recarregado a cada atualização da barra**: carregava APKs de outros apps.
- **`freezeRotation` sem permissão a cada troca de janela.**
- **Comandos que não existem na ROM**: `am task remove`, `set-windowing-mode`. Use `am stack remove` e
  sonde a capacidade uma vez.

## 8. Diário de eventos

`adb shell cat /sdcard/Android/data/com.youki.dex.claudex/files/claudex-eventos.log`: uma linha por evento
(`launch`, `fit`, `snap`, `tile`, `expand`, `favorite`, `focus`, `config`, `rail`, `shizuku`...). As linhas
de estado (`focus`/`desktop`/`config`) trazem orientação, barra, Shizuku e todas as janelas na tela. É a
primeira fonte para explicar o que o dono relata dias depois; o logcat só guarda horas. Para saber **por
que** o processo morreu: `dumpsys activity exit-info com.youki.dex.claudex`.

## 9. O Modo PC da ROM como motor de janelas (tablet Lenovo TB311FU, 04/12/2026)

Medido num Lenovo TB311FU (ZUI 17.5, Android 16, 1920×1200, 240 dpi). Decisão do dono: **o ClauDEX vira o
cérebro do Modo PC**, não o substituto dele.

**Por quê.** Fora do Modo PC toda janela livre é a **janela flutuante da ROM**: sempre por cima e, para apps
no modo "proporcional" (Chrome, apps Google), desenhada **em escala** (`scaleX=0.769`, bloco `OVF` no
`am stack list`) com `am task resize` ignorado ou com a superfície parada. Dentro do Modo PC, a janela livre
é janela de desktop: barra de título nativa (minimizar/maximizar/fechar), sem escala, sem "sempre por cima",
e **`am task resize` obedece ao pixel**. A ROM oferece o modo livre por app em Configurações > Janela
flutuante, mas só pela tela dela (a permissão `zui.permission.OVFREEFORM_CLIENT` é `signature|privileged`).

**O que o Modo PC impõe.** Enquanto ligado, a ROM **esconde do PackageManager o filtro HOME de todos os
outros apps**: o ClauDEX não pode ser a tela inicial (`not qualified for android.app.role.HOME`). Ao entrar, a
ROM guarda a tela inicial em `system pcmode_cache_home_role` e a devolve ao sair; troca a navegação para 3
botões e trava a paisagem. A barra de tarefas dela é declarada como **inset de navegação** (90 px), e a barra
de título é um `captionBar` dentro do retângulo da tarefa.

**Como o ClauDEX liga o modo.** O serviço é `ov_desktop_service` (`android.app.IOVDesktopManager`), e o
`BinderService` dele **não checa permissão**. `server/PcModeTool.kt` roda **como shell** via
`CLASSPATH=<apk> app_process / com.youki.dex.server.PcModeTool probe|set 0|1` (a receita do `ShellServer`) e
chama `isPcDesktopFeatureEnabled`, `isUnderPcDesktopMode` e `setPcModeEnabled` **pelo nome**, por reflexão:
um número de transação apontaria para outro método depois de uma atualização da ROM; um nome ausente falha
fechado (`supported=false`). O `app_process` do shell não tem bloqueio de API oculta.

| Arquivo | Papel |
|---|---|
| `server/PcModeTool.kt` | o lado shell: sonda e liga/desliga, uma linha de saída (`pcmode supported=… active=…`) |
| `utils/PcMode.kt` | sonda uma vez por `Build.FINGERPRINT`; estado pela chave espelhada `system zui_pc_mode` (observável) ou, se a ROM negar a leitura, pelo serviço; **a última escolha vale** (`pcmode_wanted`: quem ligou/desligou por último, o dono na tela da ROM ou o ClauDEX) |
| `utils/DesktopMode.kt` | `WMShell desktopmode moveTaskToDesk <id>`: tira uma tarefa de tela cheia para janela **na mesma tarefa** (relançar abria uma 2ª tarefa do Chrome); usado só se o `help` do WM Shell listar |

**O que muda no ClauDEX com o modo ligado** (`PerfectServer`, só ligação):
- `railMode()` = trilho do retrato **ou** Modo PC: a barra e a alça somem, o trilho da direita (favoritos,
  Janelas, Opções) é a porta de entrada.
- A área útil não desconta a barra que o trilho substituiu; dá `[0,0][1920,1110]` (sem barra de status; a
  barra da ROM entra pelo inset de navegação).
- O piso aprendido é guardado **por motor** (`freeform_min_top_<orientação>_pc`).
- As tarefas da tela inicial são recalculadas quando o modo vira (o desktop e a barra da ROM são janelas de
  app e deixavam a área de trabalho "ocupada").
- O **maximizar** da barra de título põe a tarefa em `fullscreen`: lado a lado e expandir convertem as
  maximizadas visíveis com `moveTaskToDesk` antes de agir.
- Depois de cada virada, a barra é refeita aos 1,5 s e aos 4 s: o sinalizador muda antes da transição preta
  da ROM terminar, e o inset de navegação ainda lia 90 px (a barra assentou 67 px acima do rodapé).
- Botão **Modo PC** no painel rápido, só onde a sonda achou o recurso.

**Medido com o build `827737c`:** ligado sozinho no vínculo do Shizuku (`probe -> supported=true`,
`set 1 -> ret=true`); lado a lado de um Chrome **maximizado** com umas Configurações **minimizadas** deu
`[0,0][960,1110]` + `[960,0][1920,1110]`; o painel desligou e religou o modo; zero crash.
