# Changelog

## 0.2.0 — 2026-12-12

- Contenção: threads aguardando locks AQS com proprietário (`WAITING`/`TIMED_WAITING`, ex.: `ReentrantLock`) agora contam para o alerta; antes só monitores `BLOCKED` eram vistos. Esperas em condições, sem proprietário, continuam fora.
- Deadlock: evidência lista as threads envolvidas pelo nome e ID.
- Análise JFR: espera acumulada/máxima de `JavaMonitorEnter`, espera em `ThreadPark` e alocação amostrada por classe, com nomes legíveis (`byte[]` em vez de `[B`).
- CLI: alertas novos impressos durante o `monitor`; `record` recusa arquivo de saída existente antes de gravar; credenciais JMX configuradas pela metade geram erro claro; saída sempre em UTF-8 (sem `?` em locale POSIX/C); mensagens de erro específicas para argumentos inválidos.
- Relatório HTML: resumo ganha CPU do processo, custo de GC do último intervalo e duração da sessão.
- Versão centralizada em `io.jvmdoctor.core.Version` (CLI, painel e relatório).
- Testes: 18 → 27, incluindo gravação JFR real com contenção de monitor e de lock, alocação e GC.

## 0.1.0 — 2026-11-25

Primeiro MVP do JVMDoctor.

- Painel JavaFX com quatro áreas de diagnóstico e métricas ao vivo.
- Conexões JMX por PID local, própria JVM e endpoint remoto existente.
- Detecção de deadlocks, pressão de heap, custo agregado de GC, contenção e possível retenção.
- Captura JFR no alvo com transferência local e análise incremental.
- Relatórios HTML, CSV e thread dumps, além de CLI independente do JavaFX.
- Cenários de demonstração, testes de integração com JVM separada e CI em Java 21.
