package calcite.world;

import calcite.wire.NbtCodec;
import calcite.wire.MinecraftProtocol;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.Named;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Base64;
import java.util.Objects;

public final class LegacyFireRuleTest {
    private static CompoundTag compound(String snbt){
        return (CompoundTag)SnbtInspection.parse(snbt,true);
    }

    public static void main(String[] args)throws Exception{
        try(var stream=LegacyFireRuleTest.class.getResourceAsStream("legacy-fire-rule-26.4.1.tsv");
            var input=new BufferedReader(new InputStreamReader(Objects.requireNonNull(stream),StandardCharsets.UTF_8))){
            var pin=input.readLine();
            if(pin==null||!pin.startsWith("# pinned source 2246d8100a78d9ab7784a3907e5d95fb0e051c80:"))
                throw new AssertionError("native level fixtures not pinned");
            int levels=0,fires=0;
            for(String line;(line=input.readLine())!=null;){
                var fields=line.split("\t",-1);
                if(fields.length!=5)throw new AssertionError(line);
                String kind=fields[0],label=fields[1];
                var before=compound(fields[3]);
                if(kind.equals("level")){
                    if(label.equals("current-written-version"))LevelData.requireCurrent(before);
                    var data=LevelData.parse(before).write(0);
                    byte[] nbt=NbtCodec.writeNamed(new Named("",data));
                    if(!Arrays.equals(nbt,Base64.getDecoder().decode(fields[4])))
                        throw new AssertionError(label+": saved metadata differs from native");
                    levels++;
                }else if(kind.equals("fire")){
                    int from=Integer.parseInt(fields[2]);
                    var got=LegacyFireRule.upgrade(before,from,MinecraftProtocol.DATA_VERSION);
                    var want=compound(fields[4]).children().get("game_rules");
                    if(!got.equals(want))throw new AssertionError(label+": "+got+" != "+want);
                    if(!before.equals(compound(fields[3])))throw new AssertionError(label+": modified input");
                    if(from<4658){
                        if(LegacyFireRule.upgrade(before,from,4657)!=before)throw new AssertionError(label+": upgraded before target step");
                        if(!LegacyFireRule.upgrade(before,from,4658).equals(want))throw new AssertionError(label+": missed exact target step");
                    }else if(got!=before)throw new AssertionError(label+": reapplied a past step");
                    fires++;
                }else throw new AssertionError(kind);
            }
            if(levels!=4||fires!=11)throw new AssertionError("incomplete native level fixtures");
            System.out.println("Level metadata: four exact native typed writes, eleven detached fire-rule conversions");
        }
    }
}
