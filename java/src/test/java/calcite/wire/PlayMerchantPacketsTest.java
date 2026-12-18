package calcite.wire;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static calcite.wire.PlayMerchantPackets.*;

public final class PlayMerchantPacketsTest {
    private static final HexFormat HEX=HexFormat.of();
    private static final int PUMPKIN=446, EMERALD=1036, APPLE=1030, GOLD=1045, PEARL=1289, BOOK=1170, BREAD=1090, WATER_BUCKET=1152;
    private static final Map<String,Integer> IDS=Map.of("minecraft:pumpkin",PUMPKIN,"minecraft:emerald",EMERALD,
            "minecraft:apple",APPLE,"minecraft:gold_ingot",GOLD,"minecraft:ender_pearl",PEARL,
            "minecraft:book",BOOK,"minecraft:bread",BREAD,"minecraft:water_bucket",WATER_BUCKET);
    private static final List<Offer> BOOK_OFFERS=List.of(
            offer(PUMPKIN,6,EMERALD,1,null,0,12,10,2,0.05f,5),
            offer(PUMPKIN,6,APPLE,4,null,2,16,5,-8,0.05f,-6),
            offer(EMERALD,5,GOLD,3,null,8,8,7,0,0.125f,0),
            offer(PEARL,15,BREAD,6,new ItemCount(BOOK,2),0,3,12,0,0.1f,10),
            offer(WATER_BUCKET,1,BOOK,2,null,0,4,1,8,0.25f,4));

    public static void main(String[] args) throws Exception {
        int previews=0, packets=0, requests=0;
        byte[] villagerBody=null;
        try(var bytes=PlayMerchantPacketsTest.class.getResourceAsStream("/calcite/wire/merchant-wire-779.txt");
            var lines=new BufferedReader(new InputStreamReader(bytes,StandardCharsets.UTF_8))){
            for(String line;(line=lines.readLine())!=null;){
                var parts=line.split(" ");
                switch(parts[0]){
                    case "m" -> {
                        var data=HEX.parseHex(parts[2]);
                        var p=switch(parts[1]){
                            case "villager" -> presentation(200,BOOK_OFFERS,4,300,true).orElseThrow();
                            case "wandering" -> presentation(9,List.of(BOOK_OFFERS.getLast(),BOOK_OFFERS.getFirst()),0,0,false).orElseThrow();
                            case "wire_empty" -> new Offers(0,List.of(),0,0,false,false);
                            default -> throw new AssertionError(parts[1]);
                        };
                        if(parts[1].equals("villager"))villagerBody=data;
                        check(readOffers(data).equals(p)&&Arrays.equals(data,writeOffers(p)),"exact native merchant "+parts[1]);
                        packets++;
                    }
                    case "s" -> {
                        var data=HEX.parseHex(parts[2]);
                        var selected=new Select(switch(parts[1]){
                            case "first" -> 0;case "correct" -> 3;case "negative" -> -1;case "absent" -> 2048;
                            default -> throw new AssertionError(parts[1]);
                        });
                        check(readSelect(data).equals(selected)&&Arrays.equals(data,writeSelect(selected)),"exact native trade select");
                        requests++;
                    }
                    case "v" -> {
                        int hint=Integer.parseInt(parts[2]);
                        var computed=preview(BOOK_OFFERS,hint,item(parts[3],parts[4]),item(parts[5],parts[6]),PlayMerchantPacketsTest::max);
                        check(computed.activeOffer().orElse(-1)==Integer.parseInt(parts[7])
                                && computed.product().equals(item(parts[8],parts[9])),"exact original merchant preview "+parts[1]);
                        previews++;
                    }
                    default -> throw new AssertionError("unknown fixture row");
                }
            }
        }
        check(previews==16 && packets==3 && requests==4,"complete native corpus");
        int[] prices={9,1,5,16,1};
        for(int i=0;i<prices.length;i++){
            var offer=BOOK_OFFERS.get(i);
            check(firstCost(offer,max(offer.first().itemId()))==prices[i],"first cost "+i);
        }
        check(presentation(0,List.of(),0,0,false).isEmpty(),"producer suppresses an empty offers list");
        malformed(villagerBody);
        System.out.println("Merchant: 7 exact original packet bodies and 16 real original menu previews, including price clamp, stock and signed hints.");
    }

    private static void malformed(byte[] nativeBody)throws Exception{
        if(nativeBody==null)throw new AssertionError("missing merchant corpus");
        for(int i=0;i<nativeBody.length;i++){
            byte[] prefix=Arrays.copyOf(nativeBody,i);
            reject(()->readOffers(prefix),"merchant truncated body");
        }
        reject(()->readOffers(Arrays.copyOf(nativeBody,nativeBody.length+1)),"trailing merchant bytes");
        reject(()->readSelect(HEX.parseHex("340000")),"trailing trade selection");
        var r=new PacketReader(nativeBody);
        r.varInt();r.varInt();r.varInt();
        r.varInt();r.varInt();
        byte[] predicate=nativeBody.clone();
        predicate[r.position()]=1;
        reject(()->readOffers(predicate),"unhandled cost predicate");
        r.varInt();r.varInt();r.varInt();
        byte[] patch=nativeBody.clone();
        patch[r.position()]=1;
        reject(()->readOffers(patch),"unhandled merchant result patch");
        r.varInt();r.varInt();r.bool();
        byte[] inconsistent=nativeBody.clone();
        inconsistent[r.position()]=1;
        reject(()->readOffers(inconsistent),"inconsistent out-of-stock marker");
    }

    private static Offer offer(int cost,int qty,int result,int count,ItemCount second,int uses,int most,int xp,int price,float scale,int demand){
        return new Offer(new ItemCount(cost,qty),new ItemCount(result,count),Optional.ofNullable(second),uses,most,xp,price,scale,demand);
    }

    private static Optional<ItemCount> item(String id,String count){
        int qty=Integer.parseInt(count);
        return qty==0?Optional.empty():Optional.of(new ItemCount(IDS.get(id),qty));
    }

    private static int max(int item){return item==PEARL?16:item==WATER_BUCKET?1:64;}

    @FunctionalInterface private interface Checked{void run()throws Exception;}
    private static void reject(Checked action,String what)throws Exception{
        try{action.run();}catch(ProtocolException expected){return;}
        throw new AssertionError("Accepted "+what);
    }
    private static void check(boolean ok,String what){if(!ok)throw new AssertionError(what);}
}
