# Changelog

## 0.1.0 — 2026-11-25

Primeiro MVP do JVMDoctor.

- Painel JavaFX com quatro áreas de diagnóstico e métricas ao vivo.
- Conexões JMX por PID local, própria JVM e endpoint remoto existente.
- Detecção de deadlocks, pressão de heap, custo agregado de GC, contenção e possível retenção.
- Captura JFR no alvo com transferência local e análise incremental.
- Relatórios HTML, CSV e thread dumps, além de CLI independente do JavaFX.
- Cenários de demonstração, testes de integração com JVM separada e CI em Java 21.
