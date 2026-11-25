# Arquitetura

O desktop e a CLI compartilham o mesmo núcleo. As decisões de diagnóstico não dependem do JavaFX.

```mermaid
flowchart TD
  Target["JVM alvo"] -->|JMX| Sampler["JmxSampler"]
  Sampler --> Snapshot["Snapshot imutável"]
  Snapshot --> Diagnostics["Diagnóstico por evidências"]
  Snapshot --> History["Histórico: 300 amostras"]
  Diagnostics --> UI["Painel JavaFX"]
  History --> Report["HTML / CSV / stacks"]
  Diagnostics --> Report
  Target -->|FlightRecorderMXBean| Recording["JFR no alvo"]
  Recording -->|stream binário| File["Arquivo JFR local"]
  File --> Analyzer["JfrAnalyzer"]
  Analyzer --> UI
  Analyzer --> Report
```

## Conexão e coleta

`JvmConnection` resolve `self`, PID local ou URL JMX. Em Attach, inicia o agente de gerenciamento **local**, se necessário, obtém o endereço e desanexa a Attach API. O conector JMX permanece aberto durante a sessão. Fechá-lo não desativa o agente local já iniciado no alvo.

`JmxSampler` lê MXBeans de memória, runtime, threads, sistema operacional e GC. As métricas opcionais usam `-1` ou ausência explícita. Contadores de GC são acumulados; o diagnóstico calcula deltas com `System.nanoTime()` para evitar interferência de ajustes no relógio de parede.

As chamadas JMX de uma amostra não são atômicas: threads podem terminar entre a leitura de IDs e a leitura de stacks. Entradas nulas são descartadas. Uma amostra contém um timestamp UTC para exportação.

`GcInfo` é uma extensão disponível em JVMs compatíveis, não uma exigência da interface padrão `GarbageCollectorMXBean`. O amostrador soma apenas os pools de tipo `HEAP` e seleciona a coleta com maior `endTime`. Coletas ocorridas entre polls podem não ser observadas. A chave coletor/ID evita contar a mesma observação mais de uma vez. A janela de evidências mantém até 180 observações distintas.

## Concorrência do monitor

Um `ScheduledExecutorService` com uma thread realiza conexão, coleta, exportação e JFR. `Platform.runLater` entrega apenas resultados prontos ao JavaFX. A mesma fila serial evita que o conector seja fechado durante uma leitura. Uma conexão nova recria o amostrador e o diagnóstico, limpando histórico e resumo JFR da sessão anterior.

Após três falhas consecutivas, a conexão é fechada e a interface sinaliza a perda. As últimas amostras permanecem exportáveis. Reconectar inicia outra sessão. Durante operações longas no worker, o desktop permanece responsivo, mas novos polls aguardam.

Chamadas JMX remotas não têm timeout configurável no MVP. Uma conexão de rede travada pode reter o worker. Isso é uma limitação conhecida, não um mecanismo de cancelamento implementado.

## Gravação JFR

`JfrRecorder` cria uma gravação própria no alvo usando o perfil `profile`, limite de retenção de aproximadamente 64 MiB e duração máxima de 120 s. Não modifica gravações de outros clientes. Ao exportar, para a gravação se ainda estiver rodando, abre um stream de 64 KiB por bloco e grava em um temporário no computador cliente. Só então move para o destino final, sem substituir um arquivo existente.

Uma falha de transferência remove o temporário e conserva a gravação, permitindo nova tentativa enquanto a sessão existe. Desconectar ou trocar de alvo fecha a gravação pertencente ao JVMDoctor: salve antes de desconectar. Encerramento abrupto do cliente não garante limpeza remota imediata, mas a duração configurada limita o período ativo.

`JfrAnalyzer` percorre os eventos de forma incremental. As contagens por tipo/método são limitadas a 5.000 chaves, com um bucket adicional. O p95 usa as durações exatas até 10.000 pausas; depois usa reservoir sampling e indica estimativa. Somente frames superiores de `jdk.ExecutionSample` compõem a lista de métodos amostrados.

## Dados e segurança

- O monitor não solicita GC, não altera flags de heap e não tenta resolver deadlocks automaticamente.
- Thread dumps, nomes de threads e arquivos JFR podem conter informações internas. Revise-os antes de compartilhar.
- HTML escapa textos vindos da JVM e não carrega scripts nem dependências externas.
- O CSV contém apenas timestamps ISO e valores numéricos, sem campos livres provenientes do alvo.
- Credenciais JMX vêm do ambiente e não são gravadas nos relatórios.
- Arquivos exportados usam as permissões e políticas do sistema local; não há criptografia adicional.
