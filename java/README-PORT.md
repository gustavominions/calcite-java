# Calcite Java — guia de continuação

Estado em 19/12/2026, após o commit `6de6f10d8`. Este é o roteiro de passagem para continuar o porte na branch `java-port`.

## Regras de trabalho

- Portar o comportamento do Calcite para Java 21. Preservar formatos, ordem de execução, sementes, decisões e tratamento de erros da referência.
- Trabalhar na `java-port`. Enviar commits ao GitHub em marcos coerentes. Mensagens em inglês, curtas, casuais e inteiramente minúsculas, como `port legacy world settings`.
- Usar o FastSH em todos os comandos de terminal. O executável informado está em `C:\Users\tokkime\Downloads\fastsh-windows-x86_64.exe`.
- Exemplo no PowerShell para executar um comando pelo FastSH

  ```powershell
  & 'C:\Users\tokkime\Downloads\fastsh-windows-x86_64.exe' run -q 'git status --short --branch'
  ```

- Primeiro escrever todo o Java restante. Adiar builds, testes, replays e benchmarks até terminar a escrita. Uma medição solicitada explicitamente pode exigir compilação e replay para essa finalidade.
- Depois compilar, corrigir, executar os testes afetados e os replays integrais. Rodar os cenários de sessão, falha e reinício. Corrigir e repetir os testes necessários.
- Só após a paridade funcional medir e otimizar TPS, latência, memória e GC sob a mesma carga do original.
- Separar arquivos por frente de trabalho. O coordenador integra mudanças e cuida dos commits. Se houver menos agentes disponíveis, alternar as frentes.
- Não contar codecs, árvores de comandos, fixtures ou caminhos isolados como comportamento jogável integrado. Não alterar o denominador ou excluir casos para aumentar o percentual.
- Preservar saves existentes, dados desconhecidos e isolamento entre clientes. Não publicar bundles oficiais, executáveis nativos ou assets locais.

## Estado medido

O replay integral mais recente foi executado no Windows com os hashes Vanilla publicados, sem exports externos e sem o adaptador nativo Calcite. A revisão medida foi `edbccfdb1`.

| Resultado | Casos |
| --- | ---: |
| Correspondências Vanilla | 78.790 |
| Não implementados | 6.641 |
| Erros Java | 70 |
| Divergências | 55 |
| Excluídos pela plataforma | 420 |
| Total | 85.976 |

Isso representa **91,6419% de correspondência e 8,3581% sem correspondência comprovada nesse recorte**. O total inclui 73.010 correspondências de sintaxe de comandos. O resultado não mede a conclusão do servidor jogável.

Após a medição, `6de6f10d8` corrigiu nomes de banners e o retorno de migrações sem alteração. O recorte `datafix` passou de 349 para 361 correspondências. O total integral ainda não foi medido novamente. O Java de produção compilou para a medição.

O último replay Linux contra o Calcite sincronizado `faf2c24c` foi em `42ae7411` e registrou 81.861 / 85.976, ou 95,2138%. O ambiente e os recursos diferem da medição Windows. Os dois números não representam uma regressão comparável. Manter também o Calcite base `2246d810` e os hashes Vanilla em eixos separados. Registrar à parte os quatro desvios conhecidos de SNBT profundo perante Vanilla.

Ver [medição Windows](docs/JAVA-MEASUREMENT-2026-12-19.md), [estado de paridade](docs/JAVA-PARITY-STATUS.md) e [inventário por caso](docs/JAVA-COVERAGE-INVENTORY.md).

## O que já existe

- Servidor online opcional com autenticação, dono compartilhado de mundo, tickets, streaming, movimento, desconexão e reentrada. Há caminhos de transferência e persistência por dimensão.
- Terreno, biomas, densidade, superfície, carvers, luz, estruturas e diversas features têm implementações. Foram ampliados templates, monumentos, árvores, vegetação, gelo, corais e sculk.
- Migração parcial de chunks, entidades, block entities, jogadores e itens. Há etapas de mundos planos e buffet, configurações de geração, scoreboard, mapas, eventos de chefes e textos de itens.
- Há inventário, crafting, equipamento, mineração, drops, consumo, efeitos, morte e respawn em caminhos suportados. Foram ligados fogos, élitros, baldes, snowballs, residentes e reprodução de algumas espécies.
- O host de plugins possui ciclo de vida, callbacks e operações delimitadas de mundo, comandos, permissões e eventos. Há suporte parcial ao ABI original.
- O Java compilou após correções de integração. A medição não verifica todos esses caminhos em uma sessão real.

## Roadmap e checklist

### 1. Mundo e geração

- [ ] Completar funções de densidade, routers de configurações, caches, interpolação, ruído e metadados. Investigar os 70 erros e 38 divergências de densidade do replay Windows.
- [ ] Completar features e modificadores de colocação, incluindo tipos ainda recusados em `PlacedBlockFeature`. Cobrir predicados, sobrevivência, ordem dos sorteios e atualização de vizinhos.
- [ ] Completar terreno, superfície, carvers, biomas e decoração de Overworld, mundos planos, Nether e End. Investigar as 10 divergências de terreno.
- [ ] Completar estruturas, processadores, templates, marcadores, entidades, loot, referências entre chunks e POIs. Revisar caminhos limitados de monumentos e outras estruturas.
- [ ] Integrar geração sob demanda, tickets, cancelamento, iluminação e envio ordenado à sessão normal. Preservar chunks existentes e alterações do jogador.
- [ ] Completar relógios, armazenamento e transferências entre dimensões. Preparar cenários de fronteira, cancelamento e reinício com sementes fixas.

### 2. Saves, migração e NBT

- [ ] Completar fixes históricos na ordem correta por versão e composição de fixes, incluindo dados malformados. Revisar os casos restantes de `datafix` e `filefix`.
- [ ] Completar migração de `level.dat`, arquivos auxiliares, configurações de geração, chunks, entidades, passageiros, POIs, ticks e dados de jogadores.
- [ ] Completar conversões de itens aninhados, equipamentos, encantamentos, textos e eventos, livros, placas, vasos, spawners e entidades de bloco. Revisar leitura leniente histórica, inclusive a etapa 1650.
- [ ] Completar codecs de componentes, holders e tags com registros autenticados. Preservar dados desconhecidos e limites de aninhamento.
- [ ] Ligar gravação incremental e autosave aos donos reais. Definir ordenação segura entre saves de jogadores, chunks e entidades físicas.
- [ ] Completar recuperação de falhas de disco, desligamento e reinício. Isolar falhas por jogador e impedir sobrescrita ou gravações parciais.
- [ ] Registrar os quatro desvios NBT conhecidos perante Vanilla separadamente da paridade com Calcite.

### 3. Simulação e itens

- [ ] Ligar todos os ticks de blocos, fluidos, redstone, vizinhos e regras de sobrevivência ao loop real.
- [ ] Completar física, colisão, navegação, IA, spawn por bioma e estrutura, limites de spawn, despawn e persistência de entidades.
- [ ] Ampliar espécies e residentes. Completar combate de mobs, projéteis, loot, variantes, tosquia, tingimento, regeneração de lã, reprodução e crescimento.
- [ ] Completar dano, armadura, encantamentos, efeitos, projéteis, morte e respawn, incluindo hardcore, experiência, camas e âncoras.
- [ ] Completar itens e componentes do inventário selado, dados aninhados, ferramentas, poções, consumíveis, equipamento, durabilidade e hashes de rede.
- [ ] Completar receitas especiais e formatos restantes, crafting 2×2 e 3×3, cliques de contêiner, retorno e queda de itens sem perda.
- [ ] Integrar blocos interativos, comandos executados, estatísticas e resultados ao save e às atualizações dos clientes.

### 4. Plugins e protocolo

- [ ] Completar o ABI original, seus tipos, funções e eventos. Conferir motivos de spawn, snapshots e flags ainda ausentes.
- [ ] Completar operações de entidades, inventário, comida, mundo, permissões, tarefas e armazenamento. Respeitar prioridades, cancelamento e falhas de callbacks.
- [ ] Integrar carregamento, descarregamento, isolamento e recuperação de plugins ao ciclo de vida real.
- [ ] Completar comandos executáveis, argumentos, seletores, permissões, sugestões e respostas pelo servidor.
- [ ] Ligar fluxos de rede restantes ao jogo, incluindo inventário, interação, entidades, chat, estatísticas, recursos e mudança de dimensão.
- [ ] Conferir limites e validação por conexão. Falha de escrita ou desconexão de um cliente deve preservar os demais.

### 5. Sessão jogável de ponta a ponta

- [ ] Concluir dois sockets autenticados no mesmo dono e na mesma trava de mundo.
- [ ] Cobrir entrada em Play, movimento, chunks, saída e reconexão de ambos.
- [ ] Cobrir ID duplicado, abandono antes de Play e falha de escrita de um cliente com o outro ativo e seu save preservado.
- [ ] Garantir que ambos se vejam e interajam na mesma área, usem inventário e alterem o mundo.
- [ ] Exercitar geração, simulação, plugins, autosave, troca de dimensão, desligamento e reabertura pelo caminho normal.
- [ ] Remover restrições de fixtures conforme o comportamento equivalente for integrado.

### 6. Inventário de referência

Os números abaixo são do replay Windows limitado em `edbccfdb1`, antes da correção posterior de `datafix`. Incluem casos que precisam de assets externos ou de execução em Linux.

| Grupo | Não implementados |
| --- | ---: |
| Sintaxe de comandos | 1.803 |
| Migração de dados | 1.350 |
| Itens | 680 |
| Features | 640 |
| Entidades de bloco | 348 |
| Texto | 247 |
| Superfície | 246 |
| Carvers | 227 |
| Pasta do mundo | 224 |
| Packs | 222 |
| Registros | 167 |
| Filefix | 175 |
| Densidade | 131 |
| Ambiente | 92 |
| Estruturas | 89 |
| Total | 6.641 |

- [ ] Revisar cada caso pendente no manifesto selado e separar falta real de recursos ou plataforma.
- [ ] Investigar 70 erros Java e 55 divergências do replay. As divergências foram densidade 38, terreno 10, NBT 4, migração 2 e itens 1.
- [ ] Executar os casos específicos de cada plataforma. O Linux excluiu 385 casos Windows, enquanto o Windows desta rodada excluiu 420 casos Linux.
- [ ] Preparar exports locais de registros, bundle, superfície, carvers, estruturas e features com seus hashes. Manter os recibos dos adaptadores nativos.
- [ ] Atualizar o painel com resultados reais, mantendo atividade Git separada da paridade.

### 7. Após terminar a escrita

- [ ] Compilar o Java e módulos opcionais. Corrigir erros.
- [ ] Executar testes dos caminhos afetados e corrigir falhas.
- [ ] Executar replay integral Linux e Windows nas plataformas adequadas, com os mesmos assets e recibos.
- [ ] Comparar Calcite base, Calcite sincronizado e Vanilla separadamente. Guardar revisão, hashes, opções e resultados.
- [ ] Executar cenários completos de login, dois clientes, falha, save e reinício. Corrigir e repetir.
- [ ] Atualizar o estado de paridade, o inventário por caso e o painel.

### 8. Após a paridade funcional

- [ ] Medir TPS, latência, memória e GC contra o original sob a mesma carga.
- [ ] Otimizar gargalos identificados e verificar novamente a paridade e o desempenho.

## Referências

- [Guia de replay e opções](docs/JAVA-ORACLE.md)
- [Inventário e execução Windows](docs/JAVA-COVERAGE-INVENTORY.md)
- [Sessão e suíte](docs/JAVA-REPLAY-SUITE.md)
- [Plugins](docs/JAVA-PLUGINS.md)
- [Painel de progresso](tools/progress-tracker/README.md)
- Manifesto selado em `tools/reference/26.4.1-strict-manifest.json`
