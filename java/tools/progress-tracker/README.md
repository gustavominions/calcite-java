# Painel de progresso Java

Abra [index.html](index.html) no navegador. O arquivo funciona sem servidor ou conexão à rede.

O painel abre com o último replay documentado no Linux, na revisão Java `42ae7411`. O replay anterior, `41f8fb72`, está disponível no seletor. As referências nativas são diferentes e nenhum dos registros mede a versão atual do checkout. Os eixos Calcite original e Vanilla publicado são apresentados separadamente.

As áreas do mapa representam quantidades do manifesto strict-math selado. Os registros históricos não incluem resultados completos por sonda, então os blocos ficam neutros, com exceção da sintaxe de comandos. A opção de foco remove comandos apenas do mapa. A distribuição dos casos não implementados foi fornecida pelo usuário para o último replay. As áreas funcionais agrupam os tamanhos do inventário.

Use **Importar replay JSON** para consultar um relatório local de esquema 1 produzido por `java/tools/parity_inventory.py`. O painel confere o denominador e as contagens por sonda. A procedência da compilação e o recibo nativo devem ser verificados no relatório original. A importação não altera arquivos nem envia dados.

## Gerar novamente

Na raiz do repositório, execute

```sh
python java/tools/progress-tracker/generate.py
```

O gerador lê o manifesto local, `snapshots.json` e `template.html`. Quando o histórico Git está disponível, registra também a quantidade de commits com alterações em `java/` após a última revisão medida até o HEAD atual, agrupados por data de commit. Essa atividade não mede paridade. O HTML conserva os valores capturados até ser gerado novamente. A opção `--output PATH` permite escolher outro destino.

Os totais e as referências históricas vêm de [Estado de paridade](../../docs/JAVA-PARITY-STATUS.md). Atualize `snapshots.json` com resultados registrados. O manifesto está em `java/tools/reference/26.4.1-strict-manifest.json`.
