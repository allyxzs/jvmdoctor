# Validação

## Versão 0.2.0 — 12/12/2026

Ambiente: Linux x86_64, OpenJDK 21.0.13.1, JavaFX 21.0.5. O ambiente de execução não permite downloads do Maven Central nem sockets TCP a partir da JVM, então a compilação foi feita com `javac` usando os JARs oficiais do JavaFX/JUnit baixados separadamente, e os testes rodaram pelo JUnit Platform Console. O `./mvnw verify` completo roda na CI (GitHub Actions, JDK 21).

- **23 testes executados localmente, 0 falhas** (diagnóstico, relatórios, CLI, credenciais e análise JFR real), mais 3 dos 4 testes de integração JMX (própria JVM, alvo inválido, JFR inválido).
- O teste de integração que conecta em outra JVM (Attach + RMI em loopback) **não pôde rodar neste ambiente** por restrição de sockets TCP da JVM; ele continua na suíte e roda na CI. Total da suíte: **27 testes**.
- CLI exercitada de verdade: `--help`, `list`, `monitor self` com relatório, `record self` e `analyze` de uma gravação real com contenção de monitor (espera acumulada de 3,2 s), contenção de `ReentrantLock` via `ThreadPark` (2,1 s), alocação amostrada por classe e pausas de GC.
- Bugs medidos e corrigidos nesta versão: contenção de locks AQS invisível ao alerta, `record` desperdiçando a janela de gravação antes de recusar arquivo existente (4,2 s → 0,09 s até o erro), credenciais JMX pela metade ignoradas em silêncio e acentos virando `?` em locale POSIX/C.
- Capturas em `assets/` são de sessões reais da CLI e do relatório gerado; as telas do painel em `docs/images/` são da 0.1.0 e não foram refeitas (sem display neste ambiente).

## Versão 0.1.0 — 25/11/2026

## Ambiente e resultado

- Linux x86_64, OpenJDK 21.0.13.1, Maven 3.9.9 e JavaFX 21.0.5.
- Compilação e empacotamento: **BUILD SUCCESS**.
- **18 testes executados, 0 falhas, 0 erros, 0 ignorados**, no modo JMX/TCP.
- CLI exercitada para gravação, análise e monitoramento de outro processo.
- Quatro telas JavaFX capturadas do aplicativo real, com renderização por software em ambiente gráfico headless. Não são mockups.

Comando da suíte para ambientes que não permitem os sockets locais da Attach API:

```bash
./mvnw verify -Djvmdoctor.test.tcp=true
```

O teste nesse modo inicia uma JVM descartável com JMX/RMI **apenas em loopback**, em porta dinâmica, sem autenticação, para comunicar exclusivamente os processos do teste. Isso não é uma configuração recomendada para produção. A fixture termina o processo ao concluir, inclusive em falhas.

## O que foi exercitado

| Componente | Verificações |
|---|---|
| Diagnóstico | Deltas monotônicos, GC desconhecido/resetado, limites de pressão, IDs de deadlock, tendência persistente, observações duplicadas, aquecimento, heap estável, padrão de recuperação e janela limitada |
| Relatórios | Escape HTML de conteúdo não confiável, estrutura do CSV, criação de thread dump, exportações independentes e rejeição de histórico vazio |
| JMX | Memória e threads reais da própria JVM e de outra JVM, ciclo real com dois ReentrantLocks e falha de leitura após encerramento do alvo |
| JFR | Captura real, transferência, leitura de eventos e pausas de GC, rejeição de arquivo inválido, proteção contra sobrescrita e nova tentativa de exportação |
| JavaFX | Inicialização, conexão JMX, gráficos com amostras reais, tabela/stacks de threads, resumo de GC e abertura de uma gravação real |

## Limites desta validação

A ativação de Attach por PID foi bloqueada pelos sockets Unix restritos do ambiente de execução. O caminho está implementado, mas **não foi validado de ponta a ponta neste ambiente**. A suíte padrão `./mvnw verify` usa Attach e a CI está configurada para executá-la em um runner Linux convencional; a CI não foi executada remotamente durante a entrega.

Conexões JMX com autenticação/TLS, redes externas, Windows e macOS não foram exercitadas. A captura headless valida a composição do painel, mas não substitui testes de usabilidade e diálogos nativos em cada sistema operacional. Não houve teste de carga com milhares de threads nem benchmark de overhead.

Os testes do detector de retenção usam séries controladas para cobrir cenários positivos e negativos. O cenário de demonstração é limitado e intencional; não representa um diagnóstico de vazamento em produção.
