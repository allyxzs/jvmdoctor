<div align="center">

# JVMDoctor

### Entenda o que sua JVM está fazendo.

Diagnóstico local de memória, garbage collection e concorrência.<br>
De uma anomalia no gráfico até as threads, os locks e o perfil de execução.

![Versão 0.2.0](https://img.shields.io/badge/Vers%C3%A3o-0.2.0-55dfc0?style=flat-square)
![CI](https://github.com/allyxzs/jvmdoctor/actions/workflows/ci.yml/badge.svg)
![Testes 27](https://img.shields.io/badge/Testes-27_passando-55dfc0?style=flat-square)
![Java 21](https://img.shields.io/badge/Java-21-ecb56b?style=flat-square)
![JavaFX](https://img.shields.io/badge/UI-JavaFX_21-83a0f4?style=flat-square)
![JMX + JFR](https://img.shields.io/badge/Engine-JMX_%2B_JFR-55dfc0?style=flat-square)
![License MIT](https://img.shields.io/badge/License-MIT-d9e6f5?style=flat-square)

[Começar](#começar) · [Recursos](#recursos) · [Demonstração](#demonstração) · [Como funciona](docs/ARCHITECTURE.md) · [Diagnóstico](docs/DIAGNOSTICS.md)

![Painel JVMDoctor em execução](docs/images/overview.png)

*Captura real do aplicativo JavaFX monitorando a JVM de demonstração. Os problemas são provocados intencionalmente nesse processo separado.*

</div>

## Novidades da 0.2.0

- **Contenção de locks AQS visível:** threads aguardando `ReentrantLock` (estado `WAITING` com proprietário) agora contam para o alerta de contenção — antes, só monitores `BLOCKED` eram vistos e um gargalo de lock passava despercebido.
- **Deadlock com nomes:** a evidência lista as threads envolvidas pelo nome e ID, não só IDs.
- **Análise JFR mais profunda:** tempo de espera acumulado/máximo de `JavaMonitorEnter`, espera em `ThreadPark` (locks AQS) e alocação amostrada por classe (`byte[]`, não `[B`).
- **CLI que avisa na hora:** alertas novos impressos durante o `monitor`; `record` recusa arquivo existente antes de gravar (sem desperdiçar a janela de captura); credenciais JMX pela metade (`JVMDOCTOR_JMX_USER` sem senha, ou vice-versa) geram erro claro em vez de serem ignoradas em silêncio; saída sempre em UTF-8, sem `?` no lugar dos acentos em locale POSIX/C.
- **Relatório com contexto:** CPU do processo, custo de GC do último intervalo e duração da sessão no resumo.
- Testes: 18 → **27**, incluindo gravação JFR real com contenção de monitor e de lock, alocação e GC.

![CLI do JVMDoctor em sessão real](assets/print-cli.png)

*Sessão real da CLI: ajuda, listagem de JVMs e monitoramento com relatório.*

![Análise JFR com contenção e alocação](assets/print-jfr.png)

*Análise de uma gravação real com contenção provocada: espera de monitores e de locks, alocação por classe e métodos amostrados.*

![Relatório HTML gerado](assets/print-report.png)

*Relatório HTML offline gerado pela sessão acima, com o novo resumo.*

## Por que JVMDoctor?

Heap subindo, threads paradas e pausas de GC podem ter causas bem diferentes. O JVMDoctor reúne sinais de uma JVM em um painel e explica **qual evidência gerou cada recomendação**. O objetivo é orientar a investigação sem transformar uma oscilação de memória em um diagnóstico definitivo.

A versão **0.2.0** é um MVP para uso local e investigações pontuais. Inclui conexão por PID, conexão a um endpoint JMX existente, interface desktop e CLI sem dependências externas de runtime além do JDK.

## Recursos

| Área | O que está implementado |
|---|---|
| **Heap** | Uso, comprometimento, limite máximo e gráfico temporal; memória não heap no CSV. |
| **Garbage collection** | Contagem e tempo acumulados; custo agregado por intervalo; leitura de observações pós-GC quando suportadas. |
| **Possível vazamento** | Heurística de crescimento persistente após coletas, com mínimo de evidências e explicação dos limites. |
| **Threads** | Estados, CPU entre amostras quando habilitada, locks aguardados, proprietários e stacks de até 32 frames. |
| **Deadlocks** | Detecção por `ThreadMXBean`, incluindo sincronizadores quando a JVM os suporta; threads envolvidas destacadas. |
| **Flight Recorder** | Iniciar perfil no alvo, parar, transferir `.jfr` localmente e analisar arquivos existentes. |
| **Análise JFR** | Pausas de GC (total, máxima e p95), contenção de monitores e de locks AQS com tempo de espera, alocação amostrada por classe e métodos mais amostrados. |
| **Relatórios** | HTML independente com gráfico e recomendações, CSV de métricas e thread dump em texto. |
| **CLI** | Listar JVMs, monitorar, gravar JFR e analisar arquivos sem ambiente gráfico. |

Não há telemetria nem envio automático de dados. A conexão remota ocorre somente com o endpoint informado pelo usuário.

## Começar

**Requisitos:** JDK **21** completo (com Attach API e JFR), acesso a Maven Central na primeira compilação e ambiente gráfico para o painel. O Maven Wrapper está incluído. No Linux, JavaFX requer GTK 3 e bibliotecas gráficas do sistema. Use a CLI em servidores sem display.

```bash
# Compilar, executar os testes e gerar o JAR
./mvnw verify

# Abrir o painel desktop
./mvnw javafx:run
```

No Windows, substitua `./mvnw` por `.\mvnw.cmd` no PowerShell. Se a extração do ZIP não preservar a permissão no Linux/macOS, execute `chmod +x mvnw scripts/demo.sh`.

1. Clique em **Atualizar JVMs** e selecione o processo desejado, ou informe o PID.
2. Clique em **Conectar**. A coleta ocorre a cada segundo, com até 300 amostras retidas.
3. Explore as abas **Visão geral**, **Threads**, **Garbage collection** e **Flight Recorder**.
4. Use **Exportar relatório** para salvar HTML, CSV e thread dump em uma nova subpasta.

O alvo `self` monitora a própria JVM do JVMDoctor. É útil para testar a interface, mas não representa o comportamento de outra aplicação.

> A conexão por PID exige, normalmente, o mesmo usuário do sistema operacional e o mesmo namespace de processos. O Attach inicia o agente de gerenciamento local da JVM alvo. Processos com Attach desativado não aceitam esse modo.

## Demonstração

![Demonstração da CLI e do relatório](assets/demo.gif)

*CLI, análise JFR e relatório em sequência (capturas reais da 0.2.0).*

O projeto inclui uma aplicação propositalmente problemática, executada em **outro processo**, com heap limitado. Nenhuma falha é injetada em aplicações externas.

**Terminal 1 — inicie a aplicação de demonstração:**

```bash
./scripts/demo.sh mixed 180
```

No Windows:

```powershell
.\scripts\demo.ps1 -Scenario mixed -Seconds 180
```

O processo imprime seu PID. No painel, atualize a lista, selecione `io.jvmdoctor.demo.DemoApp` e conecte.

| Cenário | Comportamento |
|---|---|
| `healthy` | Carga leve e estável, sem retenção intencional ou deadlocks. |
| `memory` | Retém até 96 MiB e solicita GC a cada 3 s para tornar a tendência observável. |
| `gc` | Cria buffers temporários e solicita GC periodicamente. |
| `deadlock` | Cria um ciclo real entre duas threads e dois `ReentrantLock`. |
| `mixed` | Combina retenção, buffers temporários e deadlock. |

A demonstração termina após o tempo informado (180 s por padrão). O cenário de memória é **retenção limitada**, não um vazamento sem limite. A suspeita de retenção pode aparecer após pelo menos 60 segundos de observações pós-GC; não é instantânea. A aplicação de demonstração chama `System.gc()`; **o monitor não força GC**.

### Threads e locks, visíveis

![Threads e deadlock detectado](docs/images/threads.png)

*Deadlock real no cenário `mixed`: o painel identifica as threads e o proprietário do lock aguardado.*

### Garbage collection com contexto

![Análise de GC](docs/images/gc.png)

*O custo agregado de GC não é apresentado como duração de pausas. Para pausas, use o JFR.*

## Java Flight Recorder

Na aba **Flight Recorder**, clique em **Iniciar JFR**, aguarde alguns segundos e use **Parar e salvar**. A captura utiliza a configuração `profile` da JVM alvo, para automaticamente em 120 s e limita a retenção em disco a aproximadamente 64 MiB. O limite é aplicado por chunks e não é uma cota rígida de bytes do arquivo final.

O arquivo é transferido por JMX para o computador que está executando o JVMDoctor. **Não é necessário compartilhar o sistema de arquivos com o servidor monitorado.** Após a parada automática, use o mesmo botão para baixar a gravação. Escolha um nome novo: o exportador não substitui um `.jfr` existente.

![Resumo de gravação JFR real](docs/images/jfr.png)

**Abrir .jfr** permite analisar gravações anteriores sem conexão ativa. O resumo identifica o arquivo e pode ser incluído no próximo relatório; um arquivo importado não é automaticamente associado à JVM conectada.

## CLI para servidores

O JAR gerado contém uma entrada de linha de comando. As funções abaixo usam apenas módulos do JDK:

```bash
java -jar target/jvmdoctor-0.2.0.jar list
java -jar target/jvmdoctor-0.2.0.jar monitor self 30 reports
java -jar target/jvmdoctor-0.2.0.jar monitor 12345 90 reports
java -jar target/jvmdoctor-0.2.0.jar record 12345 30 capture.jfr
java -jar target/jvmdoctor-0.2.0.jar analyze capture.jfr
```

Substitua `12345` pelo PID real. `monitor` recebe uma quantidade de amostras (1–3600), com uma espera de 1 s entre coletas; o relatório conserva as últimas 300. `record` aceita uma duração de 1 a 120 segundos e recusa de imediato um arquivo de saída já existente, antes de gravar. Durante o `monitor`, cada alerta novo é impresso com severidade, evidência e código, não apenas contado. A saída da CLI é sempre UTF-8, mesmo em servidores e contêineres com locale POSIX/C. `java -jar ... --help` mostra a sintaxe.

O comando `java -jar` abre a **CLI**. Para o desktop, use `./mvnw javafx:run`, que resolve os módulos e as bibliotecas nativas JavaFX.

## Conexão JMX remota

O campo de conexão também aceita uma URL existente:

```text
service:jmx:rmi:///jndi/rmi://servidor:9010/jmxrmi
```

Configure autenticação e TLS no servidor segundo a política do seu ambiente. A ferramenta usa as configurações padrão de confiança TLS do JDK cliente; ela não instala certificados nem desativa validações. Forneça credenciais somente por `JVMDOCTOR_JMX_USER` e `JVMDOCTOR_JMX_PASSWORD`, quando necessárias; nunca as coloque na URL ou em arquivos versionados.

RMI pode anunciar outro host/porta além do registro. Ambos precisam estar acessíveis. O MVP não fornece assistente de configuração de TLS, túnel SSH nem timeout configurável de chamadas JMX. A interface permanece fora da thread de coleta, mas uma chamada de rede travada pode bloquear novas operações de coleta até a conexão falhar. Detalhes: [guia de diagnóstico](docs/DIAGNOSTICS.md).

## Relatórios que acompanham a investigação

Cada exportação cria uma pasta nova:

```text
jvmdoctor-<data UTC>-<identificador>/
├── report.html   # resumo, gráfico, achados atuais e recomendações
├── samples.csv   # histórico de métricas retido
└── threads.txt   # stacks da última amostra
```

O HTML funciona offline e não usa JavaScript. O CSV registra valores desconhecidos como `-1`; não os interprete como zero. Os achados e as stacks representam a **última amostra**, não um histórico completo de incidentes. O gráfico do relatório usa a sequência de amostras; o CSV preserva os timestamps UTC.

## Critérios transparentes

- **Heap sob pressão:** uso ≥85% do máximo, quando o máximo é conhecido.
- **GC elevado:** custo agregado ≥10% no intervalo. Coletores podem se sobrepor, portanto o índice pode superar 100%.
- **Contenção:** pelo menos 3 threads aguardando monitores (`BLOCKED`) ou locks com proprietário (`WAITING`/`TIMED_WAITING`, ex.: `ReentrantLock`) na amostra. Esperas em condições, sem proprietário, não contam.
- **CPU elevada:** carga recente do processo ≥85% da capacidade reportada pelo sistema.
- **Possível retenção:** ≥6 observações pós-GC distintas, ≥60 s, crescimento ≥8 MiB **e** ≥5% do heap máximo, inclinação ≥1 MiB/min, R² ≥0,70 e ≥75% dos intervalos ascendentes.

A heurística usa a soma das regiões de heap após a coleta mais recente disponível, inclusive coletas jovens. Aquecimento, caches e comportamento do coletor podem gerar suspeitas sem vazamento. Apenas a última coleta visível de cada intervalo é observada. [Veja os critérios e suas limitações](docs/DIAGNOSTICS.md).

## Desenvolvimento e qualidade

```bash
./mvnw verify
```

A suíte (27 testes) cobre cálculos por intervalo, limites e falsos positivos da heurística, contenção de monitores e de locks AQS, escape HTML e exportação, erros claros da CLI, credenciais JMX pela metade e análise de uma gravação JFR real com contenção, alocação e GC. Um teste de integração inicia **outra JVM**, conecta por Attach/JMX, detecta um deadlock real, captura e transfere um JFR, verifica eventos de GC e simula o encerramento do alvo. A CI está configurada para executar essa suíte em Linux com JDK 21. Consulte a [validação desta entrega](docs/VALIDATION.md) para os resultados e as rotas que não puderam ser exercitadas neste ambiente.

Estrutura:

```text
src/main/java/io/jvmdoctor/
├── core/     # conexão, amostragem, modelo e diagnóstico
├── jfr/      # controle de gravação e leitura de eventos
├── report/   # HTML, CSV e thread dump
├── ui/       # painel JavaFX
├── cli/      # comandos sem interface gráfica
└── demo/     # cenários reproduzíveis em processo separado
```

## Limites do MVP

- ThreadMXBean observa **threads de plataforma**, não virtual threads.
- Diagnóstico de vazamento é uma suspeita explicada; não há análise de dominadores, heap dumps ou GC roots integrada.
- Coletores e JVMs sem a extensão `GcInfo` podem fornecer métricas básicas sem a tendência pós-GC.
- CPU por thread aparece como N/D quando a JVM não a expõe ou a medição está desativada; o monitor não altera essa configuração.
- A coleta de stacks de muitas threads pode ter custo perceptível. O histórico de 300 amostras pode consumir memória em aplicações com milhares de threads.
- Não há alertas persistentes, múltiplos alvos simultâneos, ajustes automáticos de flags ou instalador desktop.
- O painel pausa a coleta enquanto transfere ou analisa JFR e exporta relatórios, pois essas operações compartilham um worker serial.
- Validado em Linux x86_64 com JDK 21. Windows e macOS usam as dependências nativas JavaFX resolvidas pelo Maven, mas não foram executados nesta validação.

## Próximos passos

- Intervalo de coleta e limites de diagnóstico configuráveis.
- Histórico persistente de achados e comparação entre sessões.
- Integração com ferramentas de análise de heap dump.
- Visualizações JFR para virtual threads e alocação.
- Pacotes desktop com `jpackage`.

## Referências

[JMX / ManagementFactory](https://docs.oracle.com/en/java/javase/21/docs/api/java.management/java/lang/management/ManagementFactory.html) · [ThreadMXBean](https://docs.oracle.com/en/java/javase/21/docs/api/java.management/java/lang/management/ThreadMXBean.html) · [FlightRecorderMXBean](https://docs.oracle.com/en/java/javase/21/docs/api/jdk.management.jfr/jdk/management/jfr/FlightRecorderMXBean.html) · [OpenJFX](https://openjfx.io/openjfx-docs/)

Licença [MIT](LICENSE).
