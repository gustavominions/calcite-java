package calcite.world;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.GZIPInputStream;
import calcite.wire.NbtCodec.StringTag;

/** Native retained dry face shapes, never a destructive/empty result. */
public final class StockSavedMultifaceUpgradeSourceTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    public static void main(String[] args)throws IOException{
        int stone=-1,air=-1,retained=0,changed=0,empty=0,special=0,specialChanged=0;
        var seen=new HashSet<Integer>();var all=new HashSet<Integer>();
        try(var in=new BufferedReader(new InputStreamReader(new GZIPInputStream(Objects.requireNonNull(
                StockSavedMultifaceUpgradeSourceTest.class.getResourceAsStream("/calcite/runtime/stock-saved-multiface-upgrade-native.tsv.gz"))),StandardCharsets.US_ASCII))){
            for(String line;(line=in.readLine())!=null;){
                var p=line.split("\\t");if(p[0].equals("T")){stone=Integer.parseInt(p[1]);air=Integer.parseInt(p[2]);continue;}
                if(!p[0].equals("N")&&!p[0].equals("P"))continue;
                int a=Integer.parseInt(p[1]),b=Integer.parseInt(p[2]),before=Integer.parseInt(p[3]),expected=Integer.parseInt(p[4]);
                int[] neighbors=new int[6];Arrays.fill(neighbors,air);int[] reads={0};
                if(p[0].equals("N")){
                    all.add(before);for(int d=0;d<6;d++)if((b&(1<<d))!=0)neighbors[d]=stone;
                    int actual=SavedDryUpgrade.retainedMultiface(before,d->{check(d==reads[0]++,"native six-direction read prefix");return neighbors[d];});
                    if(expected==air){check(actual<0&&reads[0]<=6,"empty native result outside admitted owner");empty++;}
                    else{
                        check(actual==expected&&reads[0]==6,"native complete retained face projection "+line);
                        seen.add(before);retained++;if(actual!=before)changed++;
                    }
                }else{
                    neighbors[(a+1)%6]=stone;neighbors[a]=b;
                    int actual=SavedDryUpgrade.retainedMultiface(before,d->{check(d==reads[0]++,"native special material read order");return neighbors[d];});
                    check(actual==expected&&actual!=air&&reads[0]==6,"native actual static sturdy OR collision support "+line);
                    special++;if(actual!=before)specialChanged++;
                }
            }
        }
        check(all.size()==192&&seen.size()==189&&retained==10101&&changed==8106&&empty==2187&&special==108&&specialChanged==48,"complete native dry projection matrix");
        for(int before:all){int wet=FeatureFacts.property(before,"waterlogged","true");
            check(wet>=0&&SavedDryUpgrade.retainedMultiface(wet,d->{throw new AssertionError("wet reads");})<0,"all wet states refused");}
        int example=seen.stream().filter(s->FeatureFacts.property(s,"down","true")==s).findFirst().orElseThrow();
        for(int forbidden:new int[]{-1,R.blockStates().decode(new StringTag("minecraft:chest")),R.blockStates().decode(new StringTag("minecraft:moving_piston"))})
            check(SavedDryUpgrade.retainedMultiface(example,d->forbidden)<0,"unknown/dynamic/BE support refused");
        System.out.println("native retained dry multiface: 12288 mask/support rows, 10101 retained (8106 changed), 2187 empty refusals; 108 actual partial/collision/sturdy material decisions, all 192 wet states refused");
    }
}
