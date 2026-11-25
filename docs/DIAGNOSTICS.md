# Guia de diagnóstico

## Entenda o sinal antes de otimizar

| Sinal | O que mede | Próxima investigação |
|---|---|---|
| Heap alto | Uso relativo ao máximo, se conhecido | Correlacionar com carga, limites do contêiner e retenção |
| Custo GC alto | Soma de deltas de tempo dos coletores / tempo decorrido | Conferir pausas e eventos em JFR |
| Tendência pós-GC | Crescimento do heap após coletas observadas | Comparar heap dumps, dominadores e caminhos até GC roots |
| BLOCKED | Espera por monitor intrínseco no instante da coleta | Comparar locks e stacks em mais de uma amostra |
| Deadlock | Ciclo detectado pelo MXBean | Revisar ordem dos locks e estratégia de aquisição |
| CPU por thread | Delta do tempo de CPU / tempo decorrido, em % de um núcleo | Investigar métodos amostrados e trabalho desnecessário |

`WAITING` e `TIMED_WAITING` podem representar espera normal. `ReentrantLock` em deadlock pode aparecer como `WAITING`; por isso a detecção de deadlock não depende da contagem de `BLOCKED`.

## Suspeita de vazamento

A regra requer simultaneamente:

1. Pelo menos 6 observações pós-GC distintas na janela de até 180 pontos.
2. Pelo menos 60 s entre a primeira e a última coleta observada.
3. Crescimento de pelo menos 8 MiB e 5% do heap máximo conhecido.
4. Regressão linear de pelo menos 1 MiB/min, com R² ≥0,70.
5. Pelo menos 75% dos intervalos entre pontos ascendentes.

Sem limite de heap conhecido ou sem `GcInfo`, não há conclusão dessa regra. Sem nova coleta, uma amostra de heap atual não aumenta o número de evidências pós-GC.

Esse cálculo não isola o old generation nem exige full GC. Crescimento legítimo de caches, aquecimento e coletas jovens podem gerar falsos positivos. Vazamentos lentos ou intermitentes podem não atingir os limiares. Um heap dump e sua análise de retenção são etapas externas para confirmar a hipótese.

## Interpretação de GC e JFR

`getCollectionTime` depende do coletor e pode sobrepor trabalho. O índice calculado não é fração exata de CPU nem soma de pausas. O tempo de GC acumulado vem desde o início da JVM, e o índice do painel vem apenas do intervalo entre duas amostras.

O resumo JFR usa eventos `jdk.GCPhasePause` de nível superior para evitar somar fases filhas como pausas independentes. Total, máxima e p95 se referem aos eventos presentes no arquivo. `jdk.JavaMonitorEnter` representa contenção de monitores sujeita aos thresholds da configuração. Os métodos mais amostrados usam `jdk.ExecutionSample`: contagens não equivalem a tempo exato nem são um flame graph.

## Problemas de conexão

| Situação | Verificação |
|---|---|
| `AttachNotSupportedException` | JDK completo, processo Java compatível, mesmo usuário e namespace; alvo sem `-XX:+DisableAttachMechanism` |
| PID não aparece | Mesmo usuário, processo ainda ativo e ferramentas do JDK disponíveis |
| `IOException` / `ConnectException` | Processo ativo, URL correta, host/portas RMI acessíveis e caminho de saída gravável |
| `SecurityException` | Permissões de gerenciamento, credenciais JMX e política do servidor |
| `SSLHandshakeException` | Certificado do servidor e truststore do JDK cliente |
| `IllegalArgumentException` ao iniciar JFR | JVM alvo precisa expor FlightRecorderMXBean e a configuração `profile` |
| CPU por thread N/D | Contador não suportado/desativado ou primeira amostra sem baseline |
| Gráfico pós-GC vazio | Ainda não houve GC observável ou a JVM não fornece GcInfo compatível |
| `FileAlreadyExistsException` ao salvar JFR | Escolha outro nome; gravações existentes são preservadas |
| Interface não abre em servidor | Use CLI, ou execute em desktop com GTK/display compatível |

Credenciais remotas são opcionais e lidas de `JVMDOCTOR_JMX_USER` e `JVMDOCTOR_JMX_PASSWORD`. Configure TLS e controles de acesso no servidor. Não exponha um endpoint JMX sem autenticação em rede pública.

## Limites de operação

- Threads de plataforma, stacks de até 32 frames e polling nominal de 1 s.
- Janela de até 300 amostras para gráficos e relatórios; até 180 pontos para tendência pós-GC.
- Relatórios contêm achados e stacks da última amostra; CSV preserva métricas e contagem de threads em deadlock por amostra.
- A análise de um arquivo importado identifica seu nome, mas não valida identidade com a JVM atual.
- Uma sessão, um alvo e uma gravação própria por vez.
- Não há cancelamento nem timeout configurável de operações JMX remotas. Em caso de chamada travada, poderá ser necessário reiniciar o cliente.
- Salve JFR antes de trocar de alvo ou desconectar. Trocar de alvo descarta a gravação ainda não exportada desta sessão.
