package calcite.runtime;

import calcite.game.*;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.util.*;
import java.util.function.Consumer;

/** Attackerless unarmored ordinary stock fire hit, with the real existing
 * living cooldown, passive immunity, health/stat owner and presentation.
 * No lethal hit, unknown source, armor/other effects or external hurt
 * receiver is admitted by this exact held source. */
final class StockPlayerFireDamage {
    enum Kind { LAVA, ON_FIRE }
    record Type(int id,float amount,float exhaustion,Kind kind){}
    record Facts(Type lava,Type onFire){
        Type type(Kind k){return k==Kind.LAVA?lava:onFire;}
    }
    static Facts verify(PinnedVanillaRegistrySnapshot registry)throws IOException{
        if(registry==null||!registry.pristineVerifiedExport())return null;
        var data=registry.stockFireDamageData();
        var lava=verifiedType(registry,data,"minecraft:lava","lava",4F,.1F,Kind.LAVA);
        var onFire=verifiedType(registry,data,"minecraft:on_fire","onFire",1F,0F,Kind.ON_FIRE);
        return lava==null||onFire==null?null:new Facts(lava,onFire);
    }
    private static Type verifiedType(PinnedVanillaRegistrySnapshot registry,Map<String,CompoundTag> data,
            String key,String message,float amount,float exhaustion,Kind kind){
        int id=registry.networkId("minecraft:damage_type",key).orElse(-1);
        var row=data.get(key);if(id<0||row==null)return null;
        var m=row.children();
        if(!new StringTag("burning").equals(m.get("effects"))||!new StringTag(message).equals(m.get("message_id"))||
                !new StringTag("when_caused_by_living_non_player").equals(m.get("scaling")))return null;
        float ex=switch(m.get("exhaustion")){case FloatTag f->f.value();case DoubleTag d->(float)d.value();case null,default->Float.NaN;};
        if(Float.floatToRawIntBits(ex)!=Float.floatToRawIntBits(exhaustion))return null;
        for(var group:registry.tagGroups())if(group.registry().equals("minecraft:damage_type")){
            var tags=new HashSet<String>();for(var t:group.tags())if(t.ids().contains(id))tags.add(t.name());
            if(!tags.containsAll(List.of("minecraft:is_fire","minecraft:no_knockback"))||
                    tags.contains("minecraft:bypasses_cooldown")||tags.contains("minecraft:no_impact")||
                    tags.contains("minecraft:is_drowning")||tags.contains("minecraft:is_fall")||
                    tags.contains("minecraft:is_projectile")||tags.contains("minecraft:no_hurt_sound")||
                    tags.contains("minecraft:bypasses_armor")!=(kind==Kind.ON_FIRE))return null;
            return new Type(id,amount,exhaustion,kind);
        }
        return null;
    }

    private final StockPlayerTravel.Source source;
    private final int entity;
    private final StockPlayVitals vitals;
    private final StockPlayInventoryOwner inventory;
    private final StockPlayVitals.FireOffer offer;
    private final Consumer<byte[]> tracked;
    private final List<byte[]> packets;
    private PlayerHurt.Result hit;
    private StockPlayerFireDamage(StockPlayerTravel.Source source,int entity,StockPlayVitals vitals,
            StockPlayInventoryOwner inventory,StockPlayVitals.FireOffer offer,Consumer<byte[]> tracked,List<byte[]> packets){
        this.source=source;this.entity=entity;this.vitals=vitals;this.inventory=inventory;this.offer=offer;this.tracked=tracked;this.packets=packets;
    }
    static StockPlayerFireDamage prepare(StockPlayerTravel.Source source,int entity,StockPlayVitals vitals,
            StockPlayInventoryOwner inv,Kind kind,boolean immune,Consumer<byte[]> tracked,List<byte[]> packets){
        if(source.drowningType()<0||source.items().listensForPlayerDamage()||!StockPlayerTravel.empty(inv))return null;
        var offer=vitals.stockFireOffer(kind,immune);return offer==null?null:new StockPlayerFireDamage(source,entity,vitals,inv,offer,tracked,packets);
    }
    boolean ready(Vec3 position){
        return offer.hit()==null||source.step()!=null&&source.items().stockPlayerStepEmpty(position);
    }
    void appendReads(NativeResidentChunkReads.Plan reads,Vec3 p){
        if(offer.hit()==null)return;
        int x=(int)Math.floor(p.x()),z=(int)Math.floor(p.z());
        for(int cx=(x-16)>>4;cx<=(x+16)>>4;cx++)for(int cz=(z-16)>>4;cz<=(z+16)>>4;cz++)
            reads.peek(new BlockPos(cx<<4,0,cz<<4));
    }
    private void visible(byte[] bytes){tracked.accept(bytes);packets.add(bytes);}
    /** Native inside lava hurt is at the actual temporary body; periodic
     * base on_fire is at the real entering feet. The held read & receiver
     * cut was certified before either can consume damage or sound draws. */
    void apply(Vec3 p){
        if(hit!=null||!source.motion().snapshot().position().equals(p))throw new IllegalStateException("stale held fire cut");
        hit=vitals.commitStockFire(offer,inventory);
        if(hit.full()){
            try{visible(new PlayCombatPackets.Damage(entity,offer.type().id(),OptionalInt.empty(),OptionalInt.empty(),Optional.empty()).encode());}
            catch(IOException failure){throw new java.io.UncheckedIOException(failure);}
            source.step().accept(new StockPlayerTravel.Step(p,entity,"minecraft:entity.player.hurt_on_fire",1F,1F));
        }
        if(hit.accepted()&&offer.type().kind()==Kind.LAVA){
            // Native generic burn plays to everybody, including self,
            // and draws exactly one float from the returned player cursor.
            float pitch=2F+source.random().nextFloat()*.4F;
            source.step().accept(new StockPlayerTravel.Step(p,entity,"minecraft:entity.generic.burn",.4F,pitch,true));
        }
        if(offer.type().kind()==Kind.ON_FIRE)vitals.finishStockBaseFire(hit);
    }
    boolean full(){return hit!=null&&hit.full();}
    boolean healthDirty(){return hit!=null&&hit.healthDamage()>0;}
}
