package calcite.world;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.GZIPInputStream;

/** Native silent instrument-property metadata, including explicit detached BE exclusions. */
public final class StockSavedNoteUpgradeSourceTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    public static void main(String[] args)throws IOException{
        int[] reps=new int[27];Arrays.fill(reps,-1);var seen=new HashSet<Integer>();int good=0,refused=0,changed=0;
        try(var in=new BufferedReader(new InputStreamReader(new GZIPInputStream(Objects.requireNonNull(
                StockSavedNoteUpgradeSourceTest.class.getResourceAsStream("/calcite/runtime/stock-saved-note-upgrade-native.tsv.gz"))),StandardCharsets.US_ASCII))){
            for(String line;(line=in.readLine())!=null;){
                var p=line.split("\\t");if(p[0].equals("R")){
                    int i=Integer.parseInt(p[1]);check(reps[i]<0,"one native representative per instrument");reps[i]=Integer.parseInt(p[2]);
                    check(R.hasBlockEntity(reps[i])==(i>=20),"ordinary vs header BE stock identity");continue;
                }
                if(!p[0].equals("N"))continue;
                int before=Integer.parseInt(p[1]),above=Integer.parseInt(p[2]),below=Integer.parseInt(p[3]),expected=Integer.parseInt(p[4]);
                check(StockNoteInstruments.update(before,above,below)==expected,"native instrument metadata "+line);
                int[] calls={0};
                int actual=StockNoteInstruments.upgradeOrdinary(before,()->{check(calls[0]++==0,"above first");return above;},()->{check(calls[0]++==1,"below second");return below;});
                if(R.hasBlockEntity(above)||R.hasBlockEntity(below)){
                    check(actual<0&&calls[0]==(R.hasBlockEntity(above)?1:2),"header BE refused before unowned read");refused++;
                }else{
                    check(actual==expected&&calls[0]==2,"ordinary exact native metadata and read order");
                    seen.add(before);good++;if(actual!=before)changed++;
                }
            }
        }
        check(seen.size()==1350&&good==27000&&refused==378&&changed==26000&&Arrays.stream(reps).allMatch(v->v>=0),"complete native note property matrix");
        check(StockNoteInstruments.upgradeOrdinary(seen.iterator().next(),()->-1,()->{throw new AssertionError("unknown above must not read below");})<0,"unknown header refusal");
        System.out.println("native silent note metadata: 1350 states x20 support instruments = 27000 exact ordinary projections ("+changed+" changed), 378 detached BE source refusals; above-then-below order");
    }
}
