package calcite.world;

import calcite.data.JsonReader;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Direct native items-probe malformed nested-stack results, not a stock projection. */
public final class StockNestedItemDiagnosticsTest {
    private static final String RESOURCE="stock-nested-item-diagnostics-native.tsv";
    private static List<String[]> rows()throws IOException{
        var rows=new ArrayList<String[]>();
        try(var in=Objects.requireNonNull(StockNestedItemDiagnosticsTest.class.getResourceAsStream(RESOURCE));
            var reader=new BufferedReader(new InputStreamReader(in,StandardCharsets.UTF_8))){
            for(String line;(line=reader.readLine())!=null;)rows.add(line.split("\t",-1));
        }
        return rows;
    }
    static void requireExact(String label,ItemsStockOracle.Result result)throws IOException{
        for(var row:rows())if(row[0].equals(label)){
            if(row.length!=5||!row[4].equals("0"))throw new AssertionError("invalid native diagnostic fixture");
            Object output=JsonReader.parseDocument(row[3]);
            if(result.unsupported()!=null||!result.data().isEmpty()||!Objects.equals(result.output(),output)
                    ||!Boolean.TRUE.equals(result.output().get("partial"))||!(result.output().get("error") instanceof String))
                throw new AssertionError(label+" native diagnostic differs: "+result+" != "+output);
            return;
        }
        throw new AssertionError("missing native diagnostic "+label);
    }
    public static void main(String[] args)throws IOException{
        var rows=rows();
        for(var row:rows)requireExact(row[0],ItemsStockOracle.run(Map.of("from","json","to",row[1],"value",row[2]),List.of()));
        if(rows.size()!=2)throw new AssertionError("native diagnostic row count");
        System.out.println("two native stock nested-item errors/partial=true/no blobs");
    }
}
