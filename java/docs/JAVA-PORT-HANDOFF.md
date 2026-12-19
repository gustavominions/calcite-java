# Continuação do port Java

> O [README de continuação atualizado](../README-PORT.md) é a referência atual. As seções abaixo preservam os marcos históricos.

Estado de entrega em 19/12/2026. Este documento reúne as regras, o código já escrito e a fila de trabalho. O código recente ainda não foi compilado ou testado nesta rodada.

## Regras de trabalho

- Trabalhar na branch `java-port`.
- Portar o comportamento do Calcite para Java, preservando a ordem das operações, os formatos e as decisões da referência.
- **Escrever todo o código Java restante antes de iniciar builds, testes, replays ou benchmarks.** Depois compilar, testar, corrigir os erros encontrados e repetir os testes necessários. A inspeção do código e a revisão de diffs podem ocorrer durante a escrita.
- Deixar otimização para depois da paridade funcional. Comparar TPS, latência, memória e GC com o original sob a mesma carga.
- Enviar commits apenas em marcos coerentes. Mensagens curtas, casuais, em inglês e inteiramente minúsculas, como `add sculk patch generation`.
- Evitar alterações simultâneas nos mesmos arquivos. Cada agente informa arquivos e limites ao coordenador. O coordenador integra e envia os commits.
- Não marcar um fluxo como completo só porque existe um codec, uma árvore de comandos ou um fixture. Ligar o comportamento ao caminho normal do servidor.
- Não alterar a referência, o denominador ou excluir casos para aumentar o percentual. Preservar dados desconhecidos e não sobrescrever saves existentes.
- Não publicar bundles oficiais, builds nativos ou outros assets locais que o projeto exige fornecer separadamente.

## Estado e medida

- Último replay integral registrado em `42ae7411` no Linux, contra Calcite sincronizado `faf2c24c` — **81.861 / 85.976, 95,2138%**. Restavam 3.730 casos não implementados e 385 casos Windows não executados no Linux.
- O Calcite base é `2246d810`. Manter seus resultados separados dos do sincronizado. O eixo Vanilla publicado teve 81.857 correspondências e quatro divergências de SNBT profundo em relação ao sincronizado.
- O HEAD deste handoff tem código adicional e ainda não tem um novo replay integral. O percentual atual e a porcentagem do servidor jogável são desconhecidos.
- Os 74.813 casos de sintaxe de comandos entram no total. Sem eles, o último resultado foi 7.048 / 11.163, ou 63,14%. Sintaxe correspondente não comprova execução.
- A distribuição antiga dos 3.730 casos pendentes foi migração 1.418, itens 687, features 627, densidade 434 e outros 564. É uma fila histórica, sujeita à nova medição.
- Os 385 Windows abrangem 381 casos de allow list e quatro de packs. Exigem Windows nativo. O inventário selado e os recibos por caso são descritos em [JAVA-COVERAGE-INVENTORY.md](JAVA-COVERAGE-INVENTORY.md).

## Código já escrito

- Servidor Java com entrada online opcional, autenticação, dono compartilhado de mundo, tickets, movimento, streaming de chunks, desconexão e reentrada. Há caminhos de transferência e persistência por dimensão.
- Terreno, biomas, densidade, superfície, carvers, luz e estruturas possuem implementações. Foram ampliados templates, estruturas subterrâneas e de superfície, monumentos, árvores, raízes, decoração, vegetação, gelo, corais, goteiras e sculk.
- Migração de chunks, entidades, block entities, itens e jogadores ganhou estágios históricos, conversão de altura e biomas, tabelas de itens legados, trial spawners, placas, vasos e textos. Há codecs de componentes de itens salvos.
- Foram escritos os caminhos de opções textuais de mundos planos, presets planos e buffet, renomeações de biomas e etapas históricas das configurações de geração. A migração de `world_gen_settings` foi ligada ao migrador de dados salvos. Ainda falta verificar esses caminhos na fase de testes.
- Inventários, crafting, uso de itens, mineração, drops, equipamento, efeitos, morte, respawn e persistência têm caminhos implementados. Foram ligados fogos, élitros, baldes, snowballs, residentes, spawn e despawn limitados, combate de zumbis e reprodução de animais comuns.
- O host de plugins Wasm tem ciclo de vida e callbacks delimitados. Há operações de mundo, comandos, permissões e eventos de entrada, saída, colocação, quebra, impacto, spawn e snapshots de entidades suportadas.
- O painel local [progress-tracker](../tools/progress-tracker/index.html) mostra o último replay registrado e atividade Git. A atividade não altera o percentual medido.

Esses pontos descrevem código escrito. A integração recente pode conter erros de compilação ou diferenças de comportamento. A existência de código não fecha as etapas abaixo.

## Checklist de implementação

### 1. Mundo e geração

- [ ] Revisar todos os tipos de feature e modificadores da referência, incluindo os caminhos ainda recusados em `PlacedBlockFeature`. Completar crevasses, templates, fósseis e demais tipos que não estejam ligados.
- [ ] Completar os casos de densidade, inclusive composição de funções, ruído, interpolação e limites de configuração que faltarem no inventário.
- [ ] Completar features e decoração de biomas normais, flat, Nether e End. Conferir ordem dos sorteios, sementes, distribuição, predicados, sobrevivência e atualização de vizinhos.
- [ ] Fechar processadores e marcadores de estruturas, colocação de entidades, loot, referências entre chunks e registros de POI.
- [ ] Ligar geração sob demanda aos tickets reais do jogador, com cancelamento, iluminação e envio ordenado. Preservar chunks existentes e alterações de jogadores.
- [ ] Integrar todas as dimensões ao armazenamento e ao relógio compartilhados. Completar transferências e retorno entre dimensões.
- [ ] Preparar cenários de fronteira, pedidos cancelados, reinício e reabertura com sementes fixas para a fase de testes.

### 2. Saves, migração e NBT

- [ ] Completar todos os fixes históricos por versão e sua ordem, inclusive dados malformados e composição de fixes.
- [ ] Fechar conversões de entidades, passageiros, equipamentos, itens, encantamentos, tags, textos e eventos, placas, vasos, spawners e block entities.
- [ ] Implementar a leitura leniente histórica de textos e livros, incluindo a etapa 1650 e casos de dados conflitantes de vasos.
- [ ] Completar migração de level.dat, dados de jogador, inventário, chunks, entidades, POIs, ticks, dimensões e arquivos auxiliares.
- [ ] Cobrir codecs de componentes, holders e tags com dados de registro autenticados. Preservar componentes desconhecidos e limites de aninhamento.
- [ ] Ligar gravação incremental e autosave aos donos reais, com ordenação segura entre jogador e entidades físicas.
- [ ] Escrever recuperação de falha de disco, desligamento e reinício. Isolar falha de um jogador e evitar gravações parciais ou sobrescrita de dados.
- [ ] Registrar separadamente os quatro desvios NBT conhecidos frente ao Vanilla publicado.

### 3. Simulação e itens

- [ ] Ligar ticks de blocos, fluidos, redstone, atualizações de vizinhos e regras de sobrevivência de todos os blocos ao loop real.
- [ ] Completar entidades, física, colisão, navegação, IA, spawn por bioma e estrutura, limites locais e globais, despawn e persistência.
- [ ] Ampliar os residentes além das espécies atuais. Completar combate de mobs, projéteis, loot e variantes de entidades.
- [ ] Ligar tosquia, tingimento e regeneração de lã, regras completas de reprodução, crescimento, variantes, estatísticas e callbacks.
- [ ] Completar combate, dano, armadura, encantamentos, efeitos, projéteis e regras de morte. Cobrir hardcore, experiência, camas, âncoras e respawn.
- [ ] Completar os itens e componentes restantes do inventário selado, incluindo dados aninhados, ferramentas, consumíveis, poções, equipamento e durabilidade.
- [ ] Completar receitas especiais e formatos não suportados, crafting 2×2 e 3×3, todos os cliques de contêiner, retorno e queda de itens sem perda.
- [ ] Integrar blocos interativos, comandos executados e todos os resultados ao save e às atualizações dos clientes.

### 4. Plugins e protocolo

- [ ] Completar o ABI original de plugins, seus tipos e todos os eventos, incluindo motivos de spawn e flags de snapshots ainda ausentes.
- [ ] Completar operações de entidades, inventário, comida, mundo, permissões, tarefas e armazenamento. Respeitar escopo, prioridades, cancelamento e falhas de callback.
- [ ] Integrar carregamento, descarregamento, isolamento e recuperação de plugins ao ciclo de vida real.
- [ ] Completar comandos executáveis, argumentos, seletores, permissões, sugestões e respostas pelo servidor.
- [ ] Conectar os fluxos de rede restantes ao jogo, incluindo pacotes de inventário, interação, entidades, chat, estatísticas, recursos e mudança de dimensão.
- [ ] Conferir limites e validação de entrada por conexão. Nenhum cliente deve alterar o estado de outro por falha de escrita ou desconexão.

### 5. Sessão jogável integrada

- [ ] Ligar dois sockets autenticados ao mesmo dono e à mesma trava do mundo.
- [ ] Cobrir entrada em Play, movimento, chunks, saída e reconexão de ambos.
- [ ] Cobrir ID duplicado, abandono antes de Play e falha de escrita de um cliente com o outro ativo.
- [ ] Garantir que ambos se vejam, interajam, usem inventário e alterem o mundo na mesma área.
- [ ] Cobrir geração, simulação, plugins, autosave, troca de dimensão, desligamento e reabertura pelo caminho normal.
- [ ] Remover restrições de fixtures à medida que o comportamento equivalente for escrito. Manter a opção de recusar operações ainda sem implementação segura.

### 6. Inventário e integração final

- [ ] Usar [JAVA-ORACLE.md](JAVA-ORACLE.md) e o manifesto selado para localizar cada caso pendente por probe e versão.
- [ ] Portar os grupos restantes de migração, itens, features, densidade e os demais grupos. Revisar casos não suportados e erros explícitos no código.
- [ ] Manter o roteiro Windows preparado e identificar dependências locais e hashes dos assets.
- [ ] Atualizar o painel apenas com recibos reais. Registrar atividade Git separadamente da paridade.

## Depois da escrita

### 7. Compilar, testar e corrigir

- [ ] Compilar o Java e os módulos opcionais. Corrigir erros de compilação.
- [ ] Executar testes dos caminhos afetados e corrigir falhas.
- [ ] Executar replay integral Linux com os assets e recibos fixados. Investigar divergências, erros e casos não implementados.
- [ ] Executar os 385 casos específicos em Windows nativo. Repetir os casos portáveis nas plataformas exigidas.
- [ ] Repetir o inventário com as referências base e sincronizada em relatórios separados. Comparar Vanilla separadamente.
- [ ] Executar cenários completos de login, dois clientes, falha, save e reinício. Guardar revisão, hashes, configuração e recibos.
- [ ] Atualizar [JAVA-PARITY-STATUS.md](JAVA-PARITY-STATUS.md) e [JAVA-COVERAGE-INVENTORY.md](JAVA-COVERAGE-INVENTORY.md) com os resultados efetivos.

### 8. Desempenho

- [ ] Após a paridade funcional, medir TPS, latência, memória e GC contra o original com a mesma carga.
- [ ] Identificar gargalos e otimizar os caminhos relevantes sem alterar resultados.
- [ ] Repetir a comparação funcional e de desempenho após as mudanças.

## Divisão sugerida de trabalho

O coordenador controla a fila e os commits. Se houver menos slots disponíveis, alternar as frentes sem editar os mesmos arquivos ao mesmo tempo.

| Responsável | Raciocínio sugerido | Área |
| --- | --- | --- |
| Coordenador / Git | Alto | Roadmap, dependências, integração e commits |
| Mundo e geração | Alto | Terreno, estruturas, features, densidade e tickets |
| Saves, migração e NBT | Alto | Fixes históricos, codecs, gravação e recuperação |
| Simulação e itens | Alto | Loop, entidades, inventário, combate e crafting |
| Plugins e sessão E2E | Alto | ABI, protocolo, callbacks e sessão compartilhada |
| QA, suíte e Windows | Médio a alto | Preparar inventário e rastreabilidade durante a escrita, executar a suíte somente na fase posterior |

## Referências úteis

- [Roadmap anterior](JAVA-PORT-ROADMAP.md)
- [Estado de paridade](JAVA-PARITY-STATUS.md)
- [Inventário e Windows](JAVA-COVERAGE-INVENTORY.md)
- [Replays e opções](JAVA-ORACLE.md)
- [Sessão e suíte](JAVA-REPLAY-SUITE.md)
- [Painel de progresso](../tools/progress-tracker/README.md)

O manifesto `java/tools/reference/26.4.1-strict-manifest.json` é a referência por caso. A checklist organiza o trabalho conhecido. Lacunas adicionais devem entrar na fila quando forem identificadas no código ou nos recibos posteriores.
