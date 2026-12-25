package calcite.plugin;

import calcite.runtime.StatisticRegistry;
import calcite.world.GeneratedStateCodec;
import calcite.wire.NbtCodec.*;
import java.io.*;
import java.security.MessageDigest;
import java.util.*;
import static calcite.plugin.TypedItemEntityRegistry.*;
import static calcite.runtime.StatisticRegistry.Builtin.*;

public final class TypedItemEntityRegistryTest {
    private static final StatisticRegistry STOCK=StatisticRegistry.VANILLA_26_4_1;
    private static final CompoundTag EMPTY=new CompoundTag(Map.of());
    public static void main(String[] args)throws Exception {
        var plain=readItem(EMPTY);
        eq(plain.maxStack(),64);eq(plain.creative(),true);eq(plain.swings(),true);eq(plain.breaksBlocks(),true);
        eq(plain.useDuration(),null);eq(plain.callbacks(),0);eq(plain.base(),null);
        eq(plain.defaults().children(),Map.of("minecraft:max_stack_size",new IntTag(64),"minecraft:enchantments",EMPTY,
                "minecraft:repair_cost",new IntTag(0),"minecraft:dispense_behavior",new StringTag("minecraft:default")));

        var toolDef=tag("max_stack",new FloatTag(1.9f),"components",tag("max_stack_size",new IntTag(42),"max_damage",new IntTag(25),
                "repair_cost",new IntTag(2),"custom_data",new StringTag("{foo:3b}"),"not a valid id",new IntTag(7)),
                "block",new StringTag("test:gate"),"base",new StringTag("stick"),"creative",new ByteTag((byte)0),
                "use_duration",new LongTag(4294967336L),"crafting_remainder",new StringTag("test:left"),
                "swings",new FloatTag(0f),"breaks_blocks",new DoubleTag(0d),"callbacks",words("use_tick","finish","release","stacked_on","stacked_on_me","dispense","use_tick"));
        var tool=readItem(toolDef);
        eq(tool.maxStack(),1);eq(tool.base(),"minecraft:stick");eq(tool.block(),"test:gate");eq(tool.useDuration(),40);
        eq(tool.craftingRemainder(),"test:left");eq(tool.creative(),false);eq(tool.swings(),false);eq(tool.breaksBlocks(),false);eq(tool.callbacks(),63);
        eq(tool.defaults().children().get("minecraft:max_stack_size"),new IntTag(1));
        eq(tool.defaults().children().get("minecraft:damage"),new IntTag(0));
        eq(tool.defaults().children().get("minecraft:repair_cost"),new IntTag(2));
        eq(tool.defaults().children().get("minecraft:custom_data"),tag("foo",new ByteTag((byte)3)));
        eq(tool.defaults().children().get("not a valid id"),new IntTag(7));
        eq(readItem(tag("max_stack",new IntTag(2),"components",tag("max_damage",new IntTag(3)))).defaults().children().containsKey("minecraft:damage"),false);
        eq(readItem(tag("max_stack",new IntTag(1),"components",tag("max_damage",new IntTag(3),"damage",new IntTag(1)))).defaults().children().get("minecraft:damage"),new IntTag(1));

        rejects(()->readItem(tag("max_stack",new IntTag(0))));
        rejects(()->readItem(tag("max_stack",new IntTag(100))));
        rejects(()->readItem(tag("max_stack",new StringTag("1"))));
        rejects(()->readItem(tag("base",new StringTag("air"))));
        rejects(()->readItem(tag("base",new StringTag("test:unknown"))));
        rejects(()->readItem(tag("use_duration",new IntTag(0))));
        rejects(()->readItem(tag("swings",new StringTag("false"))));
        rejects(()->readItem(tag("crafting_remainder",new StringTag("bad id"))));
        rejects(()->readItem(tag("callbacks",words("tick"))));
        rejects(()->readItem(tag("components",tag("repair_cost",new IntTag(1),"minecraft:repair_cost",new IntTag(2)))));
        rejects(()->readItem(tag("components",tag("custom_data",tag("calcite:item",new StringTag("test:tool"))))));
        rejects(()->readItem(tag("components",tag("custom_data",new StringTag("{\"calcite:item\":\"test:tool\"}")))));
        rejects(()->readItem(tag("components",tag("custom_data",new StringTag("[1,2,3]")))));
        rejects(()->readItem(tag("components",tag("custom_data",new StringTag("{foo:1} trailing")))));

        // Exact native defaults, and explicit numeric booleans (including fractional values).
        var e=readEntity(EMPTY,false);
        eq(e.width(),0.6f);eq(e.height(),1.8f);eq(e.eyeHeight(),1.8f*0.85f);
        eq(e.category(),"misc");eq(e.trackingRange(),5);eq(e.updateInterval(),3);
        eq(e.syncVelocity(),true);eq(e.saved(),true);eq(e.soloRider(),true);eq(e.summonable(),true);
        eq(e.attached(),false);eq(e.noGravity(),false);eq(e.noPhysics(),false);eq(e.fireImmune(),false);
        eq(e.held(),new Held(0,0,0));eq(e.pickable(),false);eq(e.ignoreRiderMoves(),false);eq(e.pickItem(),null);
        var changed=tag("template",new StringTag("marker"),"width",new FloatTag(0),"height",new FloatTag(0),
                "eye_height",new FloatTag(0),"display",new StringTag("test:marker"),"sync_velocity",new ByteTag((byte)0),
                "no_gravity",new FloatTag(.5f),"no_physics",new IntTag(1),"held",new ListTag(6,List.of(new DoubleTag(.25),new DoubleTag(-.5),new DoubleTag(1.5))),
                "saved",new ByteTag((byte)0),"solo_rider",new IntTag(0),"attached",new ByteTag((byte)1),
                "pickable",new ByteTag((byte)1),"ignore_rider_moves",new ByteTag((byte)1),"pick_item",new StringTag("test:tool"),
                "category",new StringTag("misc"),"tracking_range",new IntTag(0),"update_interval",new IntTag(1),
                "callbacks",words("tick","physics","collide","interact","hurt"),"summonable",new IntTag(0),"fire_immune",new IntTag(1));
        e=readEntity(changed,false);
        eq(e.template().name(),"minecraft:marker");eq(e.display(),"test:marker");
        eq(e.trackingRange(),0);eq(e.updateInterval(),1);eq(e.held(),new Held(.25,-.5,1.5));
        eq(e.syncVelocity(),false);eq(e.noGravity(),true);eq(e.noPhysics(),true);eq(e.saved(),false);
        eq(e.soloRider(),false);eq(e.attached(),true);eq(e.pickable(),true);eq(e.ignoreRiderMoves(),true);
        eq(e.pickItem(),"test:tool");eq(e.callbacks(),31);eq(e.fireImmune(),true);eq(e.summonable(),false);
        eq(readEntity(tag("held",new IntArrayTag(new int[]{1,2,3})),false).held(),new Held(1,2,3));
        eq(readEntity(tag("held",new ByteArrayTag(new byte[]{-1,0,2})),false).held(),new Held(-1,0,2));
        eq(readEntity(tag("held",new LongArrayTag(new long[]{1,-2,3})),false).held(),new Held(1,-2,3));
        rejects(()->readEntity(tag("width",new FloatTag(-1)),true));
        rejects(()->readEntity(tag("width",new FloatTag(Float.NaN)),true));
        rejects(()->readEntity(tag("height",new FloatTag(Float.POSITIVE_INFINITY)),true));
        rejects(()->readEntity(tag("tracking_range",new IntTag(-1)),true));
        rejects(()->readEntity(tag("update_interval",new IntTag(0)),true));
        rejects(()->readEntity(tag("held",new IntArrayTag(new int[]{1,2})),true));
        rejects(()->readEntity(tag("held",new ListTag(6,List.of(new DoubleTag(0),new DoubleTag(Double.NaN),new DoubleTag(0)))),true));
        rejects(()->readEntity(tag("template",new StringTag("test:unknown")),true));
        rejects(()->readEntity(tag("template",new StringTag("marker")),false));
        eq(readEntity(tag("template",new StringTag("marker")),true).width(),0.6f);
        rejects(()->readEntity(tag("display",new StringTag("test:view")),true));
        rejects(()->readEntity(tag("callbacks",words("dispense")),true));
        try {readEntity(tag("data",new ListTag(10,List.of(EMPTY))),true);throw new AssertionError("unbound slot codecs accepted");}
        catch(UnsupportedOperationException expected) {}

        // The resource is extracted from native entity_facts.calx, in numeric entity type order.
        // Verify the entire table including raw float bits and every serializer, and exercise
        // each template's unmodded dimensions gate through the declaration reader.
        var bytes=new ByteArrayOutputStream();var out=new DataOutputStream(bytes);
        for(int i=0;i<163;i++){
            var t=stockTemplate(i);
            eq(t.name(),STOCK.entityTypeName(i));eq(t.id(),i);
            var matching=readEntity(tag("template",new StringTag(t.name()),"width",new FloatTag(t.width()),
                    "height",new FloatTag(t.height()),"eye_height",new FloatTag(t.eyeHeight())),false);
            eq(matching.template(),t);
            rejects(()->readEntity(tag("template",new StringTag(t.name()),"width",new FloatTag(t.width()+1f),
                    "height",new FloatTag(t.height()),"eye_height",new FloatTag(t.eyeHeight())),false));
            out.writeInt(t.id());out.writeUTF(t.name());
            out.writeFloat(t.width());out.writeFloat(t.height());out.writeFloat(t.eyeHeight());
            out.writeInt(t.serializers().size());for(int s:t.serializers())out.writeInt(s);
        }
        String seal=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes.toByteArray()));
        eq(seal,"20b3066323247103213848e1769ac904c7d192ec30a44d8e7419ae388cc62aa9");

        // Appended item IDs and entity IDs are separate from (and contiguous after) stock IDs.
        var stateCodec=GeneratedStateCodec.withBlocks(List.of(new GeneratedStateCodec.Schema("test:gate",
                Map.of("open",List.of("true","false")),Map.of("open","false"))));
        var r=new TypedItemEntityRegistry(List.of(new TypedItemEntityRegistry.Named("test:tool",toolDef),new TypedItemEntityRegistry.Named("test:left",EMPTY),
                new TypedItemEntityRegistry.Named("test:other",tag("crafting_remainder",new StringTag("test:missing"),"block",new StringTag("test:gate"))),
                new TypedItemEntityRegistry.Named("test:bucket",tag("crafting_remainder",new StringTag("bucket"),"block",new StringTag("stone")))),
                List.of(new TypedItemEntityRegistry.Named("test:mover",changed)),stateCodec,Map.of("test:gate","test:other"),false);
        eq(r.itemCount(),1690);eq(r.entityCount(),164);eq(r.itemId("test:tool"),1686);eq(r.entityId("test:mover"),163);
        eq(r.craftingRemainder(1686),1687);eq(r.craftingRemainder(1687),-1);eq(r.craftingRemainder(1688),-1);
        eq(r.craftingRemainder(1689),STOCK.builtinId(ITEM,"minecraft:bucket"));eq(r.pickedItem(163),1686);
        eq(r.displayedItem(1686),STOCK.builtinId(ITEM,"minecraft:stick"));eq(r.displayedItem(1687),-1);eq(r.hasBareItems(),true);
        eq(r.customDispensed(1686),true);eq(r.customDispensed(1687),false);
        eq(r.placedDefaultState(1686),stateCodec.defaultState(stateCodec.blockType("test:gate")));
        eq(r.placedDefaultState(1689),stateCodec.defaultState(stateCodec.blockType("minecraft:stone")));
        eq(r.placedDefaultState(1687),-1);eq(r.customBlockItem("test:gate"),"test:other");
        rejects(()->new TypedItemEntityRegistry(List.of(new TypedItemEntityRegistry.Named("test:tool",EMPTY),new TypedItemEntityRegistry.Named("test:tool",EMPTY)),List.of(),stateCodec,Map.of(),false));
        rejects(()->new TypedItemEntityRegistry(List.of(new TypedItemEntityRegistry.Named("minecraft:stone",EMPTY)),List.of(),stateCodec,Map.of(),false));
        for(int i=0;i<1686;i++)eq(r.itemId(STOCK.builtinName(ITEM,i).orElseThrow()),i);
        for(int i=0;i<163;i++)eq(r.entityId(STOCK.entityTypeName(i)),i);
        System.out.println("detached typed item/entity fields: 1686 stock item IDs, 163 entity templates and dimension gates, callbacks, defaults and declared placements; "+seal);
    }
    private static CompoundTag tag(Object... fields){
        var m=new LinkedHashMap<String,Tag>();for(int i=0;i<fields.length;i+=2)m.put((String)fields[i],(Tag)fields[i+1]);return new CompoundTag(m);
    }
    private static ListTag words(String... names){return new ListTag(8,Arrays.stream(names).map(n->(Tag)new StringTag(n)).toList());}
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static void rejects(Runnable action){try{action.run();}catch(IllegalArgumentException expected){return;}throw new AssertionError("invalid definition accepted");}
}
