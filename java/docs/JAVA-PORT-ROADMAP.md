# Roadmap do port Java

> Para o estado atual e a checklist, consulte o [README de continuação](../README-PORT.md).

Para continuar a implementação, consulte o [handoff atualizado e a checklist completa](JAVA-PORT-HANDOFF.md). As seções abaixo preservam o histórico dos marcos.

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

## Marco de implementação de 19/12/2026

- A entrada `--play` compõe autenticação online, sessão compartilhada, geração por dimensão e relógio persistido. Requer um save existente e os assets descritos em `--play --help`.
- Foram ligados inventário comum, seleção, crafting 2×2 parcial, uso de alavancas e colocação de alguns blocos sólidos. A mineração aceita alguns blocos sem drops à mão. Alterações e luz são encaminhadas aos clientes com a coluna carregada.
- Foram adicionados estágios de migração de entidades e itens recentes e regras selecionadas da era 1904–2537. A migração histórica completa continua pendente.
- O inventário por caso e o roteiro de execução Windows estão preparados. Os 385 casos ainda precisam de execução nativa.
- O suporte opcional de plugins Wasm inclui ciclo de vida, callbacks delimitados e comandos com parsers escalares. Operações de mundo, tarefas regionais e cobertura integral do ABI ainda precisam de integração.
- Há combate desarmado não letal com saúde persistida. Ainda faltam morte, respawn, combate completo, mineração geral e drops físicos, entidades e IA no mundo vivo, cobertura completa de itens, geração e persistência, além dos cenários de falha e reinício. As transferências atuais exigem inventário sem itens transitórios.
- O mecanismo de crafting aceita grades até 3×3 e calcula a receita especial de reparo, preservando maldições. A entrada online usa o inventário persistido do dono para enviar o conteúdo real ao cliente.
- O servidor online carrega receitas comuns de formato fixo e sem formato do pacote original verificado, resolvendo os ingredientes pelos grupos do registro. Receitas especiais e formatos não reconhecidos seguem pendentes.
- A mesa de trabalho abre um contêiner 3×3 no jogo, com cliques, transferência rápida e retorno da grade ao fechar. Quedas físicas e alguns cliques especiais ainda estão pendentes. O retorno exige espaço no inventário.
- Foram ligados os cálculos de tingimento, transmutação e cópia de livros ao crafting, com leitura e gravação de componentes de livros e cores. O inventário agora carrega e salva equipamento, permite equipar peças comuns e envia mudanças de equipamento aos outros jogadores. O combate com armadura ainda precisa ser integrado.

Nenhum novo percentual integral foi medido neste marco. Builds, testes e benchmarks permanecem adiados até a conclusão da escrita do código.

### Implementação em andamento

- Mineração comum usa regras de ferramentas, loot do pacote original, desgaste e itens físicos. Tabelas e componentes ainda não suportados são recusados antes da alteração.
- Itens físicos têm dono por dimensão, movimento, coleta e persistência em entidades do Anvil. Escritas do jogador e dos itens ainda são separadas em caso de queda do processo.
- Combate entre jogadores encaminha dano, recuo, animação e desgaste. Morte e respawn têm fluxo para sobrevivência comum com destino seguro, incluindo `keep_inventory`. Experiência sem retenção, hardcore, camas e âncoras seguem pendentes.
- Consumíveis comuns ligam parte dos efeitos à simulação e ao save. Poções, efeitos e listeners adicionais seguem pendentes.
- Botões e placas de pressão comuns e ponderadas usam ticks e consultas de entidades disponíveis. A colocação aceita suportes de face inteira.
- A geração encaminha entidades de templates suportados para o save. Finalização de mobs de estruturas e processadores restantes seguem em implementação.
- Migração histórica ganhou estágios adicionais para entidades, blocos e componentes de itens. Tipos ainda não cobertos continuam recusados sem alterar a versão.
- O ABI de plugins ganhou operações de leitura e escrita de blocos com limites por callback. O restante do ABI e os cenários completos ainda precisam ser ligados.

Este marco registra código escrito. O inventário e a sessão completa ainda não foram medidos no HEAD.

## Marco de código seguinte

- Geração flat encaminha estruturas; templates passaram a usar processadores de regras, gravidade, desgaste, proteção e substituição de blocos. Mansões, portais arruinados, cidades do End e fósseis do Nether ganharam caminhos de colocação e marcadores.
- Pontos de interesse gerados são publicados no Anvil. Edições de blocos reconciliam seus registros no save, preservando tickets de pontos não alterados.
- Experiência física, coleta e Mending foram ligados à morte e ao inventário. Poções nomeadas e receitas especiais de fogos passaram a usar componentes persistidos.
- Consultas de comandos, incluindo lista e relógio, usam o estado do servidor. Operadores podem ser configurados explicitamente.
- Ainda faltam fluxos de simulação, componentes de itens, comandos, migrações e integração. Alguns caminhos de geração usam aleatoriedade simplificada e precisam de comparação posterior.
- O percentual integral permanece sem nova medição. Builds, testes e benchmarks seguem adiados até o fim da escrita.

### Próximo marco de código

- Minas e fortalezas do Nether agora têm colocação de peças, suportes, baús e spawners no caminho de geração.
- A migração de chunks ganhou etapas adicionais até 4996. A conversão de altura e biomas de 2832 ainda precisa ser integrada.
- Comandos de horário alteram o relógio global e encaminham a atualização aos clientes.
- Fogos lançados por uso de item têm entidade, movimento, persistência e evento visual. Dano da explosão e impulso com élitros continuam pendentes.
