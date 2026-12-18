package calcite.wire;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;

import static calcite.wire.PlayEntityPackets.*;

public final class PlayRidingPairingTest {
    public static void main(String[] args) throws Exception {
        var camelRiders=List.of(301,302);
        var boatRiders=List.of(70001,70002);
        var boat=new Passengers(66051,boatRiders);
        var holder=OptionalInt.of(70403);
        var free=OptionalInt.empty();
        var cases=new LinkedHashMap<String,List<Packet>>();
        cases.put("initial-camel",pairingRelationships(300,camelRiders,Optional.of(List.of(301)),Optional.empty(),free));
        cases.put("settled-camel",pairingRelationships(300,camelRiders,Optional.empty(),Optional.empty(),free));
        cases.put("leashed-boat",pairingRelationships(66051,boatRiders,Optional.empty(),Optional.empty(),holder));
        cases.put("second-rider",pairingRelationships(70002,List.of(),Optional.empty(),Optional.of(boat),free));
        cases.put("unpaired",pairingRelationships(500,List.of(),Optional.empty(),Optional.empty(),free));
        cases.put("relationship-order",pairingRelationships(70002,List.of(70789),Optional.empty(),Optional.of(boat),holder));
        cases.put("clear-leash",List.of(new EntityLink(66051,0)));

        var upstream=new LinkedHashMap<String,List<String>>();
        try(var in=new BufferedReader(new InputStreamReader(Objects.requireNonNull(
                PlayRidingPairingTest.class.getResourceAsStream("/wire/riding-pairing-779.tsv")),StandardCharsets.US_ASCII))) {
            for(String line; (line=in.readLine())!=null;) {
                var row=line.split("\t");
                check(row.length==2 && !upstream.containsKey(row[0]),"unique reference row");
                upstream.put(row[0],row[1].equals("-") ? List.of() : List.of(row[1].split(",")));
            }
        }
        check(upstream.keySet().equals(cases.keySet()),"all native pairing rows");
        var hex=HexFormat.of();
        int count=0;
        for(var entry:cases.entrySet()) {
            var name=entry.getKey();
            var expected=upstream.get(name);
            var emitted=entry.getValue();
            check(emitted.size()==expected.size(),name+" count");
            for(int i=0;i<emitted.size();i++) {
                check(hex.formatHex(write(emitted.get(i))).equals(expected.get(i)),name+" native bytes "+i);
                check(read(hex.parseHex(expected.get(i))).equals(emitted.get(i)),name+" decoded fields "+i);
                count++;
            }
        }
        check(count==9,"complete native riding sequence");
        System.out.println("PlayRidingPairingTest: native passenger order, leash holder and clear (9 bodies)");
    }

    private static void check(boolean ok,String message) {
        if(!ok) throw new AssertionError(message);
    }
}
