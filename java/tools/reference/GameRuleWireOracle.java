package calcite.rig.vanilla;

import calcite.wire.PlayGameRulePackets;
import io.netty.buffer.ByteBufUtil;
import io.netty.buffer.Unpooled;
import java.io.DataInputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.LinkedHashMap;
import net.minecraft.SharedConstants;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.protocol.game.ClientboundChangeDifficultyPacket;
import net.minecraft.network.protocol.game.ClientboundGameRuleValuesPacket;
import net.minecraft.network.protocol.game.GameProtocols;
import net.minecraft.network.protocol.game.ServerboundChangeDifficultyPacket;
import net.minecraft.network.protocol.game.ServerboundLockDifficultyPacket;
import net.minecraft.network.protocol.game.ServerboundSetGameRulePacket;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.gamerules.GameRule;

public final class GameRuleWireOracle {
    public static void main(String[] args)throws Exception {
        var stdout=System.out;
        SharedConstants.tryDetectVersion();Bootstrap.bootStrap();
        var registry=BuiltInRegistries.GAME_RULE;
        var rules=PlayGameRulePackets.Rule.values();
        check(registry.size()==rules.length,"stock registry size");
        for(var r:rules){
            var found=registry.get(r.ordinal()).orElseThrow();
            check(found.key().identifier().toString().equals(r.key()),"official rule ID "+r.ordinal());
        }
        var access=RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
        var client=GameProtocols.CLIENTBOUND_TEMPLATE.bind(RegistryFriendlyByteBuf.decorator(access)).codec();
        var context=new GameProtocols.Context(){
            public boolean hasInfiniteMaterials(){return false;}
            public boolean canUseCommandBlocks(){return false;}
        };
        var server=GameProtocols.SERVERBOUND_TEMPLATE.bind(RegistryFriendlyByteBuf.decorator(access),context).codec();
        int exact=0,normalized=0;
        try(var in=new DataInputStream(Files.newInputStream(Path.of(args[0])))){
            for(int i=0;i<17;i++){
                boolean clientbound=in.readBoolean();int n=in.readInt();check(n>0&&n<10000,"fixture size");
                byte[] b=in.readNBytes(n);check(b.length==n,"complete fixture");
                var body=Unpooled.wrappedBuffer(b);var enc=Unpooled.buffer();
                try{
                    if(clientbound){
                        var p=client.decode(body);
                        if(p instanceof ClientboundGameRuleValuesPacket shown){
                            check(i<4,"expected outgoing values");
                            var ordered=new LinkedHashMap<ResourceKey<GameRule<?>>,String>();
                            for(var value:PlayGameRulePackets.decodeValues(b).rules()){
                                ResourceKey<GameRule<?>> key=ResourceKey.create(Registries.GAME_RULE,Identifier.parse(value.key()));
                                ordered.put(key,value.value());
                            }
                            check(shown.values().equals(ordered),"official snapshot values, names and uniqueness "+i);
                            client.encode(enc,shown);
                            if(Arrays.equals(b,ByteBufUtil.getBytes(enc)))exact++;
                            else {
                                enc.clear();
                                client.encode(enc,new ClientboundGameRuleValuesPacket(ordered));
                                check(Arrays.equals(b,ByteBufUtil.getBytes(enc)),"official encoder in pinned snapshot order "+i);
                                normalized++;
                            }
                        }else if(p instanceof ClientboundChangeDifficultyPacket d){
                            check(i>=5&&i<=11&&(i&1)==1,"outgoing difficulty index");
                            int ascending=(i-5)/2;
                            check(d.difficulty().ordinal()==ascending&&d.locked()==((ascending&1)!=0),"difficulty update and lock bit");
                            client.encode(enc,d);
                            check(Arrays.equals(b,ByteBufUtil.getBytes(enc)),"official exact difficulty "+i);
                            exact++;
                        }else throw new AssertionError("unexpected outgoing screen packet "+p);
                    }else {
                        var p=server.decode(body);
                        if(p instanceof ServerboundChangeDifficultyPacket d){
                            check(i>=4&&i<=10&&(i&1)==0&&d.difficulty().ordinal()==(i-4)/2,"difficulty request");
                        }else if(p instanceof ServerboundLockDifficultyPacket lock){
                            check((i==12||i==13)&&lock.isLocked()==(i==13),"lock request");
                        }else if(p instanceof ServerboundSetGameRulePacket edits){
                            var repeated=PlayGameRulePackets.decodeRequest(b);
                            var expected=((PlayGameRulePackets.EditRules)repeated).edits();
                            check(edits.entries().size()==expected.size(),"exact bounded edit count");
                            for(int j=0;j<expected.size();j++){
                                var e=edits.entries().get(j);var want=expected.get(j);
                                check(e.gameRule().unwrapKey().orElseThrow().identifier().toString().equals(want.rule().key())
                                        && e.value().equals(want.value()),"ordered edit value/name "+j);
                            }
                            if(i==15)check(edits.entries().getLast().value().length()==64,"64 UTF-16 wire limit");
                            if(i==16)check(edits.entries().size()==256,"maximum size accepted");
                        }else throw new AssertionError("unexpected incoming screen packet "+p);
                        server.encode(enc,p);
                        check(Arrays.equals(b,ByteBufUtil.getBytes(enc)),"official exact request "+i);
                        exact++;
                    }
                    check(!body.isReadable(),"whole packet consumed "+i);
                }finally{body.release();enc.release();}
            }
            check(in.read()==-1,"no additional screen fixture");
        }
        check(exact+normalized==17,"all bodies checked");
        stdout.println("Official 26.4.1 game rules: "+registry.size()+" exact IDs; "+exact+" normal byte round trips, "
                +normalized+" exact encodes after restoring Calcite's snapshot key order.");
    }
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
}
