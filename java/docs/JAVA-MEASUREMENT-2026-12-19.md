# Medição do corpus no Windows

O replay Windows do código em `edbccfdb1` usou o corpus 26.4.1 e os hashes Vanilla publicados. Não foram fornecidos os exports locais de registros, terreno, carvers, estruturas ou o bundle oficial. O adaptador nativo do Calcite não foi executado. Os recortes experimentais de comandos, itens, densidade e migração foram habilitados.

| Resultado | Casos |
| --- | ---: |
| Correspondências Vanilla | 78.790 |
| Não implementados | 6.641 |
| Erros Java | 70 |
| Divergências | 55 |
| Excluídos pela plataforma | 420 |
| Total | 85.976 |

O resultado é 91,6419% de correspondências e 8,3581% sem correspondência comprovada nesse recorte. A medição inclui 73.010 correspondências de sintaxe de comandos e não mede a sessão jogável completa. O eixo Calcite nativo permanece sem medição nesta execução. Os casos Linux exigem execução naquela plataforma.

O relatório local ficou em `java/target/measure/windows-goldens.json`, com SHA-256 `7360a64deb2c1104fe296ea0abcc68f683784cd81ccfe10abae62440b936b85e`.

Depois do replay integral, a correção de nomes de banners e o retorno de migrações sem alteração elevaram o recorte `datafix` de 349 para 361 correspondências em uma nova execução parcial. O total integral acima permanece o resultado registrado antes dessa correção.
