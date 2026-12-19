# Roadmap do port Java

## Objetivo e regras

Concluir o servidor Java com comportamento equivalente ao Calcite sincronizado. Manter o Calcite base e o sincronizado como referências independentes e registrar os quatro desvios conhecidos perante o Vanilla publicado. O port só chega a 100% quando o inventário e os cenários completos forem verificados. Desempenho será medido e otimizado depois da paridade funcional.

Escrever o código restante primeiro. Depois executar testes dos caminhos afetados, replays integrais e cenários de ponta a ponta. Por fim comparar TPS, latência, memória e GC sob a mesma carga. Commits apenas em marcos, com mensagens curtas, casuais, em inglês e minúsculas, na `java-port`.

## Ponto de partida

O último replay integral documentado é `42ae7411`, Linux, contra o Calcite sincronizado `faf2c24c`. Foram 81.861 de 85.976 casos (95,2138%), 3.730 não implementados e 385 excluídos no Linux. Contra hashes Vanilla publicados foram 81.857 correspondências e quatro divergências. Sem sintaxe de comandos, 7.048 de 11.163 casos corresponderam. Esses números não medem o servidor jogável nem o HEAD atual. Os 19 acertos posteriores eram recortes. A referência base é `2246d810`; ver [estado de paridade](JAVA-PARITY-STATUS.md).

## Frentes de implementação

### 1. Mundo e geração

- Ligar geração por tickets à sessão real, com cancelamento, iluminação e envio ordenado de chunks.
- Completar estruturas, features e decoração em terreno normal e flat, biomas, carvers, densidade e fronteiras; preservar chunks existentes ao reiniciar.
- Unificar relógio e agendadores entre dimensões, permitir armazenamento simultâneo seguro e transferências de jogadores entre Overworld, Nether e End. Os donos separados atuais têm uma única concessão de armazenamento.
- Fechar 434 casos de densidade e 627 de features do último inventário, além das lacunas de terreno e estruturas identificadas no código.

### 2. Saves, migração e NBT

- Completar os 1.418 casos de migração e todos os grupos históricos de chunks, entidades, itens, entidades de bloco e dados de mundo, incluindo composição e ordem dos fixes.
- Ligar gravação incremental de chunks, luz, ticks, entidades, POIs, inventários, jogadores e metadados aos donos reais; preservar versões e dados desconhecidos.
- Cobrir autosave, falhas de escrita, desligamento e recuperação após reinício sem afetar outros jogadores. Registrar separadamente os quatro desvios NBT perante o Vanilla.

### 3. Simulação e itens

- Ligar ticks de blocos e fluidos, redstone, atualizações de vizinhos, entidades, IA, combate e regras do jogo ao loop real.
- Integrar inventário, seleção, uso, crafting, itens no chão, consumo, equipamento, durabilidade, efeitos, morte e respawn. Completar os 687 casos de itens e grupos relacionados.
- Conservar estado ao salvar e reabrir e garantir que uma falha de cliente não interrompa os demais.

### 4. Plugins e protocolo

- Concluir o ABI original e o despacho de callbacks, permissões, tarefas, armazenamento, ciclo de vida e operações de mundo em plugins reais.
- Conectar os fluxos de rede ainda desconectados ao jogo, incluindo comandos executados e respostas, e validar carregamento e descarregamento sem vazamentos.
- Manter autenticação, isolamento por jogador e transações do host coerentes com o estado persistido.

### 5. Sessão jogável e integração

- Fechar dois sockets autenticados no mesmo dono de mundo e trava. Validar entrada em Play, movimento, chunks, saída e reconexão.
- Cobrir ID duplicado, abandono antes de Play e falha de escrita de um cliente sem interromper o outro ou alterar seu save.
- Permitir que ambos se vejam e interajam na mesma área. Exercitar geração, simulação, plugins e persistência pelo caminho normal, incluindo troca de dimensão e reinício.
- Conectar os módulos das outras frentes, remover restrições de fixtures e manter a fila de integração e os commits de marco.

### 6. Inventário, QA e plataformas

- Manter o manifesto selado de 85.976 casos e classificar os 564 casos restantes dos outros grupos. Acompanhar cada caso não implementado, erro, exclusão e divergência.
- Preparar a cobertura dos 385 casos específicos do Windows para execução nativa. Conservar relatórios e recibos separados para `2246d810` e `faf2c24c`.
- Após a implementação, executar testes afetados, replay completo nas plataformas necessárias, login/jogo/falha/reinício e comparação das quatro divergências Vanilla. Arquivar revisão, referências, hashes e resultados.

## Critérios de conclusão

1. Sessão autenticada de dois clientes com interação, isolamento de falhas e reconexão.
2. Geração, luz, dimensões e saves equivalentes em corpus fixo de sementes, edições e reinícios.
3. Simulação e inventários completos pelo caminho normal do servidor.
4. Plugins do ABI original carregados e exercitados no servidor.
5. Inventário integral sem casos Java pendentes, com os 385 casos Windows executados na plataforma correta. Referências e desvios Vanilla registrados separadamente.
6. Após os cinco critérios funcionais, medir e otimizar desempenho com cargas equivalentes, preservando a paridade.

## Coordenação

Cada frente tem um responsável e arquivos próprios. O coordenador resolve dependências e alterações compartilhadas antes de integrar. Os agentes não fazem commits concorrentes. O painel em `java/tools/progress-tracker/index.html` mostra os últimos dados registrados e a atividade Git. Uma alteração no código não atualiza automaticamente a paridade medida.
