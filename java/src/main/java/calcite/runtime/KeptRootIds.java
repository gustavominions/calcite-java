package calcite.runtime;

import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.util.*;
import java.util.function.IntSupplier;

/** Calx read_kept/kept_ids for the explicitly selected native Easy kept-root
 * route, not a classifier for every unsupported Java entity. */
final class KeptRootIds {
    private static final StatisticRegistry REGISTRY=StatisticRegistry.VANILLA_26_4_1;
    private static String canonical(String name){
        if(name.indexOf(':')==-1)return "minecraft:"+name;
        if(name.startsWith(":"))return "minecraft"+name;
        return name;
    }
    static boolean armorStand(CompoundTag tag){
        return tag.children().get("id") instanceof StringTag name
                &&canonical(name.value()).equals("minecraft:armor_stand");
    }
    static void reserve(CompoundTag root,IntSupplier ids)throws IOException{
        if(!armorStand(root))throw new IllegalArgumentException("not a kept armor stand");
        var pending=new ArrayDeque<CompoundTag>();pending.push(root);
        while(!pending.isEmpty()){
            var tag=pending.pop();
            if(!(tag.children().get("id") instanceof StringTag name))continue;
            String raw=name.value();
            // ItemCodecs' id_named accepts the unqualified/default namespace form,
            // but the player and dragon special cases in kept_ids compare raw names.
            if(raw.equals("minecraft:player")||REGISTRY.builtinId(StatisticRegistry.Builtin.ENTITY_TYPE,canonical(raw))<0)continue;
            int n=raw.equals("minecraft:ender_dragon")?9:1;
            for(int i=0;i<n;i++)if(ids.getAsInt()<0)throw new IOException("invalid kept entity ID");
            if(tag.children().get("Passengers") instanceof ListTag riders){
                var entries=riders.elements();
                for(int i=entries.size()-1;i>=0;i--)if(entries.get(i) instanceof CompoundTag rider)pending.push(rider);
            }
        }
    }
}
