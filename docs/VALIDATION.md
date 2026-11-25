# Validação da versão 0.1.0

Data: 25/11/2026.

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
