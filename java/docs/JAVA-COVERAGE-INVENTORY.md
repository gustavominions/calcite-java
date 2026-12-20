# Inventário de cobertura e execução Windows

O corpus selado contém 85.976 casos. Os perfis `baseline` e `faf2c24c`
usam o mesmo corpus e revisões distintas do Calcite. Gere relatórios separados
para cada perfil. Os hashes Vanilla publicados são uma segunda referência.
Resultados do servidor jogável e dos fixtures suplementares ficam fora desse
denominador.

## Rastreabilidade por caso

Após preparar as classes e os replays, em `java/` no PowerShell

```powershell
python tools/coverage_inventory.py --reference faf2c24c `
  --upstream $Upstream --report $LinuxReport $WindowsReport `
  --cases-out target/coverage-cases.jsonl --summary-out target/coverage-summary.json `
  --gate both-full
```

Também é possível omitir `--report` para exportar apenas o
inventário selado. Aceitam-se relatórios JSON ou gzip. O programa valida
referências, contabilidade dos casos, plataforma e fingerprints pelo mesmo
validador da mesclagem. O resumo inclui SHA-256 dos recibos e do arquivo de
casos. Cada linha identifica probe, caso, versão, hash Vanilla, plataformas
aplicáveis e resultados por eixo e plataforma.

* `match` exige evidência correspondente em todas as plataformas aplicáveis.
* `pending` indica implementação ausente observada. Consulte `observed` para
  distinguir ausência Java de ausência no adaptador nativo.
* `failed` inclui divergência, erro ou evidências contraditórias.
* `unverified` indica falta de evidência aplicável. Uma exclusão por plataforma
  ou probe não selecionado não conta como correspondência.

O inventário verifica os 40 probes e 85.976 casos do corpus selado. O resumo
inclui `probe_count`, `by_platform` e `gates`. `native-full` exige
todos os casos no eixo Calcite nativo, `vanilla-full` exige todos no eixo dos
hashes Vanilla e `both-full` exige os dois. Cada caso portátil precisa de
evidência Linux e Windows. Sem `--gate`, a execução é apenas observacional.
O código de saída é 1 quando o gate solicitado permanece incompleto ou falha,
e 2 quando os dados de entrada são inválidos. O JSONL registra os índices dos
recibos que sustentam cada resultado por eixo e plataforma.

Os grupos `_windows_specific` e `_nbt_or_migration` são recortes e se
sobrepõem aos totais por probe. O segundo reúne `nbt`, `chunk_nbt`,
`datafix`, `filefix` e `block_entity`. Outros probes também podem transportar
NBT. A marca identifica o probe, sem afirmar cobertura integral do formato.
Os casos corrigidos e modernos de chunk NBT são suplementares. Consulte
[JAVA-CHUNK-NBT-ORACLE.md](JAVA-CHUNK-NBT-ORACLE.md) e registre seus recibos
separadamente. Os quatro desvios conhecidos da referência sincronizada perante
Vanilla permanecem no eixo Vanilla e no registro de divergências upstream.

## Os 385 casos Windows

Prepare Python 3.11+, JDK 21, classes compiladas, checkout Calcite fixado,
adaptador nativo Windows e recibo correspondente. O bundle oficial local deve
estar no checkout no caminho fixado pelo manifesto. Veja
[JAVA-CROSS-PLATFORM-ORACLE.md](JAVA-CROSS-PLATFORM-ORACLE.md) para a
preparação do compilador e do adaptador. Não distribua o bundle.

Em PowerShell nativo Windows, com os caminhos locais definidos

```powershell
$options = @{
  Upstream = $Upstream
  Classes = $Classes
  NativeAdapter = $Rig
  NativeReceipt = $RigReceipt
  Bundle = $Bundle
  Reference = 'faf2c24c'
  Report = 'target/windows-parity.json'
}
& ./tools/replay-windows-parity.ps1 @options
```

O roteiro chama o gate para os 381 casos de `allow_list` e quatro de
`packs`. O gate executa os dois probes, valida o relatório e exige os 385
matches tanto com Calcite quanto com os hashes Vanilla. O relatório conserva
também os casos portáteis desses probes. O código de saída é 0 para aprovação,
1 para divergência ou pendência e 2 para erro de configuração ou execução.
O resumo impresso inclui `gaps` com os IDs e estados dos casos Windows que
precisam de atenção em cada eixo.
Guarde o relatório mesmo quando houver falhas. Repita com o checkout e o
adaptador de `baseline` para registrar a outra referência. WSL fornece
evidência Linux.

O workflow manual **Java Windows parity** oferece a mesma execução em um
runner Windows x64 provisionado. Para o corpus completo, use os replays por
probe de [JAVA-ORACLE.md](JAVA-ORACLE.md), com `--record-replay-inputs`.
Reutilize a mesma árvore de classes e os mesmos assets nos dois sistemas.
O inventário só marca casos portáteis como correspondentes quando há
evidência nas duas plataformas.

## Limites

O inventário representa resultados dos recibos fornecidos e não mede o HEAD
automaticamente. Verifique os hashes de classes e os recibos do adaptador ao
arquivar resultados. Os estados não demonstram integração do jogo, execução
de comandos ou persistência ao vivo. Execute também os cenários TCP descritos
em [JAVA-REPLAY-SUITE.md](JAVA-REPLAY-SUITE.md) após concluir a implementação.
