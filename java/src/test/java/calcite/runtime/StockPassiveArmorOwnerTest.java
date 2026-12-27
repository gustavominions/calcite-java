package calcite.runtime;

import calcite.game.PlayerInventory.Equipment;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.wire.PlayScoreboardPackets.*;
import calcite.wire.ScalarItemStacks.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.SavedWorldStart;
import calcite.world.SavedWorldStartTest;
import calcite.world.StockItemData;
import calcite.world.StockStorageLootJournalWitness;
import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermission;
import java.security.MessageDigest;
import java.util.*;

/** Source-native ordinary armor on the actual stock inventory + passive scoreboard. */
public final class StockPassiveArmorOwnerTest {
    private static final String KEY="data/minecraft/scoreboard.dat",H="Alice";
    private static final UUID ID=new UUID(0,1);
    private static final ScalarItemStacks ITEMS=ScalarItemStacks.builtin();
    private static final String[] MATERIALS={"leather","copper","chainmail","iron","diamond","golden","netherite"};
    private static final String[] ITEMS_BY_SLOT={"helmet","chestplate","leggings","boots"};
    private static final Equipment[] SLOTS={Equipment.HEAD,Equipment.CHEST,Equipment.LEGS,Equipment.FEET};
    // Exact native item_defaults.calx armor ADD_VALUE amounts, by actual
    // HEAD/CHEST/LEGS/FEET slot. Turtle helmet separately has 2.
    private static final int[][] NATIVE={{1,3,2,1},{2,4,3,1},{2,5,4,1},{2,6,5,2},{3,8,6,3},{2,5,3,1},{3,8,6,3}};
    private static final PreparedCohortService.CommandAccess SILENT=new PreparedCohortService.CommandAccess(){
        public boolean give(List<UUID> ids,Stack stack,int count){throw new AssertionError();}
        public void broadcast(List<byte[]> packets){}
    };
    private static StringTag str(String s){return new StringTag(s);}
    private static CompoundTag row(Object... pairs){
        var map=new LinkedHashMap<String,Tag>();for(int i=0;i<pairs.length;i+=2)map.put((String)pairs[i],(Tag)pairs[i+1]);return new CompoundTag(map);
    }
    private static void eq(Object got,Object want){if(!Objects.equals(got,want))throw new AssertionError(got+" != "+want);}
    private static Stack item(String path,Change... changes){return new Stack(StockItemData.id("minecraft:"+path),1,List.of(changes));}
    private static Stack gear(int material,int slot){
        if(material<0)return null;
        return material==MATERIALS.length?item("turtle_helmet"):item(MATERIALS[material]+"_"+ITEMS_BY_SLOT[slot]);
    }
    private static int nativeValue(int material,int slot){return material<0?0:material==MATERIALS.length?2:NATIVE[material][slot];}
    private static void equip(StockPlayInventoryOwner owner,int head,int chest,int legs,int feet){
        int[] materials={head,chest,legs,feet};
        for(int i=0;i<4;i++)owner.inventory().setWorn(SLOTS[i],gear(materials[i],i));
    }
    private static void clear(StockPlayInventoryOwner owner){
        for(var slot:Equipment.values()){
            if(slot==Equipment.MAINHAND)owner.inventory().setMenuSlot(36,null);
            else owner.inventory().setWorn(slot,null);
        }
    }
    private static SetScore score(String objective,int value){return new SetScore(H,objective,value,Optional.empty(),Optional.empty());}
    private static void expect(MessageDigest digest,List<byte[]> actual,SetScore... expected)throws Exception{
        eq(actual.size(),expected.length);
        for(int i=0;i<expected.length;i++){
            var raw=actual.get(i);eq(PlayScoreboardPackets.decode(raw),expected[i]);
            if(!Arrays.equals(raw,expected[i].encode()))throw new AssertionError("native armor score body");
            digest.update(raw);
        }
    }
    private static Stack enchant(){
        int id=StockEnchantmentRegistry.builtin().index("minecraft:protection");
        return item("iron_helmet",new Change(Component.ENCHANTMENTS,new EnchantmentValue(id,1)));
    }
    private static Stack custom(){
        var modifier=new StockItemAttributes.Modifier(StockItemAttributes.typeId("minecraft:armor"),"minecraft:armor.helmet",8,
                StockItemAttributes.Operation.ADD_VALUE,StockItemAttributes.Slot.ANY,StockItemAttributes.Display.DEFAULT,null);
        return item("stone",new Change(Component.ATTRIBUTE_MODIFIERS,new StockItemAttributes.Modifiers(List.of(modifier))));
    }
    private static int matrix(StockPlayInventoryOwner owner)throws Exception{
        // 9 head choices incl turtle and empty, 8 choices each other slot.
        int checked=0;
        for(int h=-1;h<=MATERIALS.length;h++)
            for(int c=-1;c<MATERIALS.length;c++)
                for(int l=-1;l<MATERIALS.length;l++)
                    for(int f=-1;f<MATERIALS.length;f++){
                        equip(owner,h,c,l,f);
                        int expected=nativeValue(h,0)+nativeValue(c,1)+nativeValue(l,2)+nativeValue(f,3);
                        eq(owner.passiveArmorValue(),expected);eq(owner.passiveArmorValue(),expected);checked++;
                    }
        clear(owner);eq(owner.passiveArmorValue(),0);
        // Every ordinary piece in each wrong real slot yields zero:
        // native group_has matches only its physical armor slot.
        for(int slot=0;slot<SLOTS.length;slot++)for(int material=0;material<MATERIALS.length+(slot==0?1:0);material++){
            Stack piece=gear(material,slot);
            for(var placed:List.of(Equipment.MAINHAND,Equipment.OFFHAND,Equipment.HEAD,Equipment.CHEST,Equipment.LEGS,Equipment.FEET)){
                clear(owner);
                if(placed==Equipment.MAINHAND)owner.inventory().setMenuSlot(36,piece);
                else owner.inventory().setWorn(placed,piece);
                eq(owner.passiveArmorValue(),placed==SLOTS[slot]?nativeValue(material,slot):0);checked++;
            }
        }
        clear(owner);
        int max=ITEMS.item(StockItemData.id("minecraft:diamond_chestplate")).maximumDamage();
        owner.inventory().setWorn(Equipment.CHEST,item("diamond_chestplate",new Change(Component.DAMAGE,new NumberValue(max-1))));
        eq(owner.passiveArmorValue(),8);
        owner.inventory().setWorn(Equipment.CHEST,item("diamond_chestplate",new Change(Component.DAMAGE,new NumberValue(max))));
        eq(owner.passiveArmorValue(),0); // broken guard
        owner.inventory().setWorn(Equipment.CHEST,item("diamond_chestplate",new Change(Component.DAMAGE,new NumberValue(max)),
                new Change(Component.UNBREAKABLE,UnitValue.INSTANCE)));
        eq(owner.passiveArmorValue(),8);
        owner.inventory().setWorn(Equipment.CHEST,item("diamond_chestplate",new Change(Component.MAX_DAMAGE,null),
                new Change(Component.DAMAGE,new NumberValue(max))));
        eq(owner.passiveArmorValue(),8); // no max_damage => native not broken
        owner.inventory().setWorn(Equipment.CHEST,null);
        owner.inventory().setWorn(Equipment.HEAD,enchant());eq(owner.passiveArmorValue(),StockPassiveArmor.UNKNOWN);
        owner.inventory().setWorn(Equipment.HEAD,null);
        owner.inventory().setMenuSlot(36,custom());eq(owner.passiveArmorValue(),StockPassiveArmor.UNKNOWN);
        owner.inventory().setMenuSlot(36,null);
        owner.inventory().setWorn(Equipment.HEAD,item("iron_helmet",new Change(Component.ATTRIBUTE_MODIFIERS,null)));
        eq(owner.passiveArmorValue(),StockPassiveArmor.UNKNOWN);
        owner.inventory().setWorn(Equipment.HEAD,null);
        owner.inventory().setWorn(Equipment.BODY,item("wolf_armor"));eq(owner.passiveArmorValue(),StockPassiveArmor.UNKNOWN);
        clear(owner);eq(owner.passiveArmorValue(),0);
        return checked;
    }
    private static CompoundTag attrs(Tag... entries){return row("attributes",new ListTag(10,List.of(entries)));}
    private static void baseControls()throws Exception{
        eq(new StockPlayVitals(null).passiveArmorBase(),true);
        eq(new StockPlayVitals(attrs(row("id",str("minecraft:armor"),"base",new DoubleTag(0)))).passiveArmorBase(),true);
        eq(new StockPlayVitals(attrs(row("id",str(":armor"),"base",new FloatTag(-0F),"modifiers",new ListTag(0,List.of())))).passiveArmorBase(),true);
        eq(new StockPlayVitals(attrs(row("id",str("minecraft:movement_speed"),"base",new DoubleTag(.2)))).passiveArmorBase(),true);
        eq(new StockPlayVitals(attrs(row("id",str("armor"),"base",new DoubleTag(1)))).passiveArmorBase(),false);
        eq(new StockPlayVitals(attrs(row("id",str("armor"),"modifiers",new ListTag(10,List.of(
                row("id",str("minecraft:armor.custom"),"amount",new DoubleTag(1),"operation",str("add_value"))))))).passiveArmorBase(),false);
        eq(new StockPlayVitals(attrs(row("id",str("armor")),row("id",str(":armor")))).passiveArmorBase(),false);
        eq(new StockPlayVitals(row("attributes",str("broken"))).passiveArmorBase(),false);
    }
    private static void command(StockScoreboardCommands board,String line)throws Exception{
        if(board.execute(line,2,true,null,List.of(),SILENT).isEmpty())throw new AssertionError(line);
    }
    private static void value(SavedWorldStart owner,String objective,int expected)throws Exception{
        eq(owner.scoreReader().score(H,objective),OptionalInt.of(expected));
    }
    private static List<byte[]> observe(StockPassiveScoreCriteria observed,StockScoreboardCommands board,StockPlayVitals vitals,StockPlayInventoryOwner inventory)throws Exception{
        var status=vitals.status();
        int armor=vitals.passiveArmorBase()&&observed.inspectArmor(status)?inventory.passiveArmorValue():StockPassiveArmor.UNKNOWN;
        return observed.observe(board,ID,H,status,armor);
    }
    public static void main(String[] args)throws Exception{
        var inventory=new StockPlayInventoryOwner(null,0,()->true);int checked=matrix(inventory);
        eq(checked,4782);baseControls();
        Path temp=Files.createTempDirectory("native-passive-armor");
        try{
            Path root=Files.createDirectory(temp.resolve("world")),logs=Files.createDirectory(temp.resolve("logs"));
            SavedWorldStartTest.setUp(root);Path file=root.resolve(KEY);byte[] finalBytes;
            var digest=MessageDigest.getInstance("SHA-256");int tick=0;
            try(var owner=SavedWorldStart.openWithRescueJournal(root,logs,"world",8L<<20)){
                var board=StockScoreboardCommands.open(owner);var vit=new StockPlayVitals(null);var observed=new StockPassiveScoreCriteria();
                expect(digest,observe(observed,board,vit,inventory));eq(Files.exists(file),false);
                for(String spec:List.of("armor armor","hidden armor","xp xp","food food")){
                    owner.rescueTick(++tick);command(board,"scoreboard objectives add "+spec);
                }
                for(String spec:List.of("sidebar armor","list xp","below_name food")){
                    owner.rescueTick(++tick);command(board,"scoreboard objectives setdisplay "+spec);
                }
                expect(digest,observe(observed,board,vit,inventory));eq(owner.scoreReader().score(H,"armor"),OptionalInt.empty());
                equip(inventory,0,0,0,0);owner.rescueTick(++tick);
                expect(digest,observe(observed,board,vit,inventory),score("armor",7));value(owner,"hidden",7);
                expect(digest,observe(observed,board,vit,inventory)); // same immutable inventory and cache
                equip(inventory,3,3,3,3);owner.rescueTick(++tick);
                expect(digest,observe(observed,board,vit,inventory),score("armor",15));value(owner,"armor",15);
                inventory.inventory().setWorn(Equipment.CHEST,null);
                vit.status().setExperience(.5F,3,25,17);owner.rescueTick(++tick);
                expect(digest,observe(observed,board,vit,inventory),score("armor",9),score("xp",25));
                // Actual worn piece breaks before the accepted armor read.
                int max=ITEMS.item(StockItemData.id("minecraft:iron_helmet")).maximumDamage();
                inventory.inventory().setWorn(Equipment.HEAD,item("iron_helmet",new Change(Component.DAMAGE,new NumberValue(max-1))));
                float ignored=inventory.armorDamage(10,true);
                eq(inventory.inventory().worn(Equipment.HEAD),null);owner.rescueTick(++tick);
                expect(digest,observe(observed,board,vit,inventory),score("armor",7));
                byte[] before=Files.readAllBytes(file);
                // Unsupported custom history must not write a guessed
                // armor value after later gear changes on the same body.
                inventory.inventory().setMenuSlot(36,custom());owner.rescueTick(++tick);
                expect(digest,observe(observed,board,vit,inventory));eq(Arrays.equals(before,Files.readAllBytes(file)),true);
                inventory.inventory().setMenuSlot(36,null);equip(inventory,4,4,4,4);
                vit.status().setFood(18,0);owner.rescueTick(++tick);
                expect(digest,observe(observed,board,vit,inventory),score("food",18));value(owner,"armor",7);
                // A real replacement PlayerStatus is a new native body's
                // unset criterion cache, with ordinary equipment proven.
                vit.revive(true);owner.rescueTick(++tick);
                expect(digest,observe(observed,board,vit,inventory),score("food",20),score("armor",20));value(owner,"hidden",20);
                before=Files.readAllBytes(file);
                if(Files.getFileStore(file).supportsFileAttributeView("posix")){
                    var mode=Files.getPosixFilePermissions(file);
                    try{
                        Files.setPosixFilePermissions(file,Set.of(PosixFilePermission.OWNER_READ));
                        if(!Files.isWritable(file)){
                            clear(inventory);owner.rescueTick(++tick);
                            try{observe(observed,board,vit,inventory);throw new AssertionError("readonly armor save accepted");}
                            catch(IOException expected){}
                            eq(Arrays.equals(before,Files.readAllBytes(file)),true);value(owner,"armor",20);
                        }
                    }finally{Files.setPosixFilePermissions(file,mode);}
                }
                clear(inventory);owner.rescueTick(++tick);
                expect(digest,observe(observed,board,vit,inventory),score("armor",0));value(owner,"hidden",0);
                finalBytes=Files.readAllBytes(file);
                StockStorageLootJournalWitness.verifyKey(logs,file,KEY,14);
                System.out.println("native passive armor "+checked+" real stock slot/material combinations; 9 exact score bodies, 14 physical journal records; SHA256 "+HexFormat.of().formatHex(digest.digest()));
            }
            try(var owner=SavedWorldStart.open(root)){
                eq(Arrays.equals(finalBytes,Files.readAllBytes(file)),true);
                value(owner,"armor",0);value(owner,"hidden",0);value(owner,"xp",25);value(owner,"food",20);
            }
        }finally{try(var files=Files.walk(temp)){for(Path p:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
