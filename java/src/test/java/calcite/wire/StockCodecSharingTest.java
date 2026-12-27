package calcite.wire;

import calcite.wire.ScalarItemStacks.Stack;
import calcite.wire.ScalarItemStacks.Change;
import calcite.wire.ScalarItemStacks.Component;
import calcite.wire.ScalarItemStacks.NumberValue;
import calcite.wire.PlayContainerPackets.StackCodec;
import calcite.wire.PlayContainerPackets.SlotUpdate;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Supplier;

/** CAL-1820: actual pinned codec owner's immutable facades, never shared operation budgets. */
public final class StockCodecSharingTest {
    public static void main(String[] args)throws Exception{
        boolean baseline=args.length==1&&args[0].equals("baseline");
        var registry=ScalarItemStacks.builtin();
        List<Supplier<StackCodec<Stack>>> readers=List.of(registry::slotCodec,registry::extendedClientboundCodec,
                registry::stockEnchantmentCodec,registry::stockBundleCodec,registry::stockContainerCodec,
                registry::stockDisplayCodec,registry::stockLiteralCodec,registry::stockFoodCodec,registry::stockPotionCodec,
                registry::stockLabelCodec,registry::stockHiveCodec,registry::stockBookCodec,registry::stockPresentationCodec,
                registry::stockMapCodec,registry::stockVariantCodec,registry::stockModelCodec,registry::stockMapResultCodec,
                registry::stockCartographyResultCodec,registry::stockTemplateCodec);
        var codecs=readers.stream().map(Supplier::get).toList();
        if(!baseline){
            Set<StackCodec<Stack>> distinct=Collections.newSetFromMap(new IdentityHashMap<>());
            for(int i=0;i<codecs.size();i++){
                check(readers.get(i).get()==codecs.get(i),"view not lent "+i);
                check(distinct.add(codecs.get(i)),"different existing view aliased "+i);
            }
            check(registry.creativeDecoder()==registry.creativeDecoder(),"creative facade not lent");
        }
        var stone=new Stack(1,27,List.of());var sword=new Stack(1073,1,List.of(new Change(Component.DAMAGE,new NumberValue(7))));
        // Independently source-defined packet expectations come from the existing
        // native scalar-item fixture; this test also exercises all distinct view facades.
        ScalarItemStacksTest.main(new String[0]);
        ExtendedStockItemStacksTest.main(new String[0]);
        var digest=MessageDigest.getInstance("SHA-256");long bodies=0,refusals=0;
        try(var workers=Executors.newFixedThreadPool(4)){
            var all=new ArrayList<Future<Worker>>();
            for(int n=0;n<4;n++){
                final int id=n;
                all.add(workers.submit(()->{
                    check(ScalarItemStacks.builtin()==registry,"pinned registry owner changed");
                    var local=MessageDigest.getInstance("SHA-256");int bytes=0,rejects=0;
                    for(int round=0;round<128;round++)for(int i=0;i<readers.size();i++){
                        var codec=readers.get(i).get();
                        if(!baseline)check(codec==codecs.get(i),"foreign thread got different facade");
                        Stack s=((round+id)&1)==0?stone:sword;
                        // The real bounded slot frame, using each existing view as its
                        // codec fixture; the actual template particle path is tested separately.
                        var row=new SlotUpdate<>(0,128+round,(short)36,s);
                        byte[] encoded=PlayContainerPackets.writeSlot(row,codec);
                        check(PlayContainerPackets.readSlot(encoded,codec).equals(row),"concurrent packet "+i);
                        local.update(encoded);bytes+=encoded.length;
                        try{PlayContainerPackets.readSlot(Arrays.copyOf(encoded,encoded.length-1),codec);
                            throw new AssertionError("truncated accepted "+i);}
                        catch(ProtocolException expected){rejects++;}
                        check(Arrays.equals(encoded,PlayContainerPackets.writeSlot(row,codec)),"failed read poisoned shared facade "+i);
                        byte[] creative=registry.writeCreative((short)36,s);
                        check(PlayCreativeSlotPackets.decodeStack(PlayCreativeSlotPackets.read(creative),registry.creativeDecoder()).equals(s),
                                "creative facade budget/state");
                        local.update(creative);bytes+=creative.length;
                    }
                    return new Worker(local.digest(),bytes,rejects);
                }));
            }
            for(var f:all){var result=f.get(30,TimeUnit.SECONDS);digest.update(result.hash);bodies+=result.bytes;refusals+=result.rejects;}
        }
        check(refusals==4L*128*19,"operation fences");
        String hash=HexFormat.of().formatHex(digest.digest());
        check(hash.equals("ef231123085e6786adfeb266e2e2924fe3631ccc75a02a3240128758fe8e98e6"),"exact baseline packet digest");
        System.out.println("CAL-1820 "+(baseline?"baseline":"shared")+": 19 distinct view facades + creative; "
                +refusals+" exact slot/creative pairs and "+refusals+" failed-read isolation checks; "+bodies+" packet bytes; SHA-256 "+hash);
    }
    private record Worker(byte[] hash,int bytes,int rejects){}
    private static void check(boolean yes,String detail){if(!yes)throw new AssertionError(detail);}
}
