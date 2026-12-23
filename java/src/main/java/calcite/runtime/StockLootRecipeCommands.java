package calcite.runtime;

import calcite.command.StockGiveArguments;
import calcite.command.StockPlayerSelectors;
import calcite.command.StockRecipeArguments;
import calcite.game.BlockPos;
import calcite.game.Vec3;
import calcite.wire.NbtCodec.*;
import calcite.wire.PlayChatPresentation;
import calcite.wire.ScalarItemStacks;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.wire.TranslatableText;
import calcite.world.VanillaWorldRegistries;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ThreadLocalRandom;
import static calcite.runtime.StockCommandFeedback.*;

/** Recipe book edits and loot commands on the world owner. */
public final class StockLootRecipeCommands {
    private StockLootRecipeCommands() {}
    private static final VanillaWorldRegistries BLOCKS=VanillaWorldRegistries.v26_4_1();
    private record Target(String kind,List<PreparedCohortService.Player> players,BlockPos block,Vec3 point,int slot,Integer count) {}
    private record Drops(List<Stack> stacks,String table) {}

    public static Optional<List<byte[]>> execute(String command,int permission,boolean feedback,
            PreparedCohortService.Player source,List<PreparedCohortService.Player> players,
            PreparedCohortService.TicketedWorld world,PreparedCohortService.CommandAccess access)throws IOException {
        if(permission<2||permission>4)return Optional.empty();
        if(command.startsWith("recipe give ")||command.startsWith("recipe take ")) {
            StockRecipeArguments.Parsed parsed;
            try { parsed=StockRecipeArguments.parse(command); }
            catch(IllegalArgumentException invalid) { return reply(true,true,"command.unknown.argument"); }
            List<PreparedCohortService.Player> targets;
            try { targets=StockPlayerSelectors.select(parsed.selector(),source,players); }
            catch(StockPlayerSelectors.UnsupportedOption invalid) { return unsupported(invalid.getMessage()); }
            if(targets.isEmpty())return reply(true,true,"argument.entity.notfound.player");
            int count=access.editRecipes(targets.stream().map(PreparedCohortService.Player::id).toList(),parsed.give(),parsed.key());
            if(count<0)return reply(true,true,"argument.resource.not_found",text(parsed.key()),text("minecraft:recipe"));
            String action=parsed.give()?"give":"take";
            if(count==0)return reply(true,true,"commands.recipe."+action+".failed",text(targets.getFirst().name()));
            return reply(feedback,false,"commands.recipe."+action+".success."+(targets.size()==1?"single":"multiple"),
                    number(count),targets.size()==1?text(targets.getFirst().name()):number(targets.size()));
        }
        if(command.equals("clear")||command.startsWith("clear "))return clear(command,feedback,source,players,world,access);
        if(command.startsWith("item "))return item(command,feedback,source,players,world,access);
        if(!command.startsWith("loot "))return Optional.empty();
        var in=new StockCommandInput(command);
        try {
            in.take();
            Target target=target(in,source,players);
            if((target.kind.equals("give")||target.kind.equals("entity"))&&target.players.isEmpty())
                return reply(true,true,target.kind.equals("give")?"argument.entity.notfound.player":"argument.entity.notfound.entity");
            Drops drops=source(in,source,players,world,access);
            if(drops==null||in.more())return reply(true,true,"command.unknown.argument");
            int hits=0,last=-1;
            var ids=target.players.stream().map(PreparedCohortService.Player::id).toList();
            switch(target.kind) {
                case "give" -> {
                    for(int i=0;i<drops.stacks.size();i++) {
                        int n=access.insertLoot(ids,drops.stacks.get(i));
                        if(n>0)last=i;
                        hits+=n;
                    }
                }
                case "entity" -> {
                    int count=target.count==null?drops.stacks.size():target.count;
                    hits=access.replaceLoot(ids,target.slot,count,drops.stacks);
                    if(hits==1&&!drops.stacks.isEmpty())last=0;
                }
                case "spawn" -> {
                    var items=world.liveItems(source.dimension());
                    if(items.isEmpty())return reply(true,true,"commands.generic.failed");
                    var plan=items.orElseThrow().prepareCommandDrops(target.point,drops.stacks,ThreadLocalRandom.current());
                    if(plan.isEmpty())return reply(true,true,"argument.pos.unloaded");
                    plan.orElseThrow().commit();
                    hits=drops.stacks.size();
                    last=hits==1?0:-1;
                }
                case "insert","block" -> {
                    var hooks=world.liveHooks(source.dimension());
                    if(hooks.isEmpty())return reply(true,true,"argument.pos.unloaded");
                    var live=hooks.orElseThrow().world();
                    var storage=storage(live,target.block);
                    if(storage==null)return reply(true,true,"commands.item.target.no_container");
                    if(target.kind.equals("insert")) {
                        for(int i=0;i<drops.stacks.size();i++) {
                            if(insert(storage,drops.stacks.get(i))) {hits++;last=i;}
                        }
                    } else {
                        if(target.slot>=storage.size())return reply(true,true,"commands.item.target.no_such_slot",number(target.slot));
                        int count=target.count==null?drops.stacks.size():target.count;
                        for(int i=0;i<count;i++) {
                            int slot=target.slot+i;
                            if(slot>=storage.size()) {
                                if(i<drops.stacks.size())return reply(true,true,"command.failed");
                                break;
                            }
                            storage.set(slot,i<drops.stacks.size()?drops.stacks.get(i):null);
                            hits++;last=i;
                        }
                    }
                    storage.save();
                    hooks.orElseThrow().blocks().analogChanged(target.block);
                }
                default -> {return Optional.empty();}
            }
            String suffix=drops.table==null?"":"_with_table";
            if(hits==1&&last>=0&&last<drops.stacks.size()) {
                var stack=drops.stacks.get(last);
                var args=new ArrayList<TranslatableText.Argument>();
                args.add(number(stack.count()));args.add(new TranslatableText.Text(itemName(stack)));
                if(drops.table!=null)args.add(text(drops.table));
                return reply(feedback,false,"commands.drop.success.single"+suffix,args.toArray(TranslatableText.Argument[]::new));
            }
            return drops.table==null?reply(feedback,false,"commands.drop.success.multiple",number(hits)):
                    reply(feedback,false,"commands.drop.success.multiple_with_table",number(hits),text(drops.table));
        } catch(StockGiveArguments.Failure invalid) {
            return Optional.of(List.of(new PlayChatPresentation.SystemMessage(invalid.text(),false).encode()));
        } catch(StockPlayerSelectors.UnsupportedOption invalid) {
            return unsupported(invalid.getMessage());
        } catch(IllegalArgumentException|StockBlockLoot.UnsupportedLoot invalid) {
            return reply(true,true,"commands.generic.failed");
        }
    }

    private static Optional<List<byte[]>> clear(String command,boolean feedback,PreparedCohortService.Player source,
            List<PreparedCohortService.Player> players,PreparedCohortService.TicketedWorld world,
            PreparedCohortService.CommandAccess access)throws IOException {
        try{
            var in=new StockCommandInput(command);in.take();
            var targets=in.more()?select(in.take(),source,players):List.of(source);
            if(targets.isEmpty())return reply(true,true,"argument.entity.notfound.player");
            java.util.function.Predicate<Stack> predicate=stack->true;
            if(in.more()){
                String operand=in.take();
                predicate=calcite.command.StockItemTest.compile(operand,name->{
                    try{return world.blockLoot().orElseThrow(IllegalArgumentException::new).itemTagIds(name);}
                    catch(StockBlockLoot.UnsupportedLoot unsupported){throw new IllegalArgumentException(unsupported);}
                },name->{
                    try{return world.blockLoot().orElseThrow(IllegalArgumentException::new).enchantmentTagIds(name);}
                    catch(StockBlockLoot.UnsupportedLoot unsupported){throw new IllegalArgumentException(unsupported);}
                });
            }
            int most=-1;
            if(in.more()){
                String count=in.take();
                if(!count.matches("-?[0-9]+"))throw new IllegalArgumentException();
                most=Integer.parseInt(count);
                if(most<0)return reply(true,true,"argument.integer.low",number(most),number(0));
            }
            if(in.more())return reply(true,true,"command.unknown.argument");
            int total=0,changed=0,available=0;
            String only=null,last=null;
            for(var player:targets){
                int count=access.clearCommandItems(player.id(),predicate,most);
                if(count<0)continue;
                available++;
                last=player.name();
                if(count>0){changed++;only=player.name();total+=count;}
            }
            if(total==0){
                if(available==1)return reply(true,true,"clear.failed.single",text(last));
                return reply(true,true,"clear.failed.multiple",number(available));
            }
            String kind=most==0?"test":"success";
            if(changed==1)return reply(feedback,false,"commands.clear."+kind+".single",number(total),text(only));
            return reply(feedback,false,"commands.clear."+kind+".multiple",number(total),number(changed));
        }catch(StockPlayerSelectors.UnsupportedOption unsupported){return unsupported(unsupported.getMessage());}
        catch(IllegalArgumentException invalid){return reply(true,true,"command.unknown.argument");}
    }

    private static Optional<List<byte[]>> item(String command,boolean feedback,PreparedCohortService.Player source,
            List<PreparedCohortService.Player> players,PreparedCohortService.TicketedWorld world,
            PreparedCohortService.CommandAccess access)throws IOException {
        var in=new StockCommandInput(command);
        try{
            in.take();
            String operation=in.take();
            if(!java.util.Set.of("modify","replace","fill","override").contains(operation))return Optional.empty();
            boolean modify=operation.equals("modify");
            if(!in.take().equals("entity"))return Optional.empty();
            var targets=select(in.take(),source,players);
            if(targets.isEmpty())return reply(true,true,"argument.entity.notfound.entity");
            String slotName=in.take();
            int[] destinations=physicalRange(slotName);
            if(destinations==null){
                int slot=slotName.equals("player.cursor")||slotName.equals("horse.chest")?499:
                        slotName.matches("player\\.crafting\\.[0-3]")?copySlot(slotName):slot(slotName);
                if(!(slot>=0&&slot<36||slot==98||slot==99||slot==499||slot>=500&&slot<504))
                    return reply(true,true,"commands.item.target.no_such_slot",text(slotName));
                destinations=new int[]{slot};
            }
            java.util.function.UnaryOperator<Stack> modifier=null;
            List<calcite.game.PlayerInventory.PickedStack<Stack>> provider=null;
            Stack known=null;
            if(modify){
                if(in.remaining()!=1)return reply(true,true,"command.unknown.argument");
                var loot=world.blockLoot().orElseThrow(()->new IllegalArgumentException("loot unavailable"));
                var compiled=loot.commandModifier(in.take());
                var random=world.commandLootRandom(source.dimension()).orElseThrow(()->new IllegalArgumentException("level random unavailable"));
                modifier=old->compiled.apply(old,random);
            }else{
                String method=in.take();
                if(method.equals("from")){
                    if(!in.take().equals("entity"))return Optional.empty();
                    var sources=select(in.take(),source,players);
                    if(sources.isEmpty())return reply(true,true,"argument.entity.notfound.entity");
                    String sourceSlotName=in.take();
                    int[] from=physicalRange(sourceSlotName);
                    if(from==null)from=switch(sourceSlotName){
                        case "player.crafting.*"->new int[]{500,501,502,503};
                        case "weapon.*"->new int[]{98,99};
                        default->new int[]{copySlot(sourceSlotName)};
                    };
                    if(in.remaining()>1)return reply(true,true,"command.unknown.argument");
                    StockBlockLoot.CommandModifier change=null;
                    java.util.random.RandomGenerator random=null;
                    if(in.more()){
                        var loot=world.blockLoot().orElseThrow(()->new IllegalArgumentException("loot unavailable"));
                        change=loot.commandModifier(in.take());
                        random=world.commandLootRandom(source.dimension()).orElseThrow(()->new IllegalArgumentException("level random unavailable"));
                    }
                    // Native items_from reads every source before any destination writes.
                    // An empty source is a copied empty stack, not a missing slot.
                    var copies=new ArrayList<calcite.game.PlayerInventory.PickedStack<Stack>>();
                    for(var player:sources)for(int slot:from){
                        var read=access.readCommandCopy(player.id(),slot);
                        if(read.isEmpty())return reply(true,true,"commands.item.source.no_such_slot",text(sourceSlotName));
                        copies.add(read.orElseThrow());
                    }
                    // A modifier runs over every gathered stack in source order, even if a
                    // single-slot replacement ultimately consumes only the first.
                    if(change!=null){
                        for(int i=0;i<copies.size();i++)
                            copies.set(i,new calcite.game.PlayerInventory.PickedStack<>(change.apply(copies.get(i).stack(),random),-1));
                    }
                    provider=List.copyOf(copies);
                }else if(method.equals("with")){
                    if(in.remaining()<1||in.remaining()>2)return Optional.empty();
                    String operand=in.take();
                    if(in.more())operand+=" "+in.take();
                    var parsed=StockGiveArguments.parse("give @s "+operand);
                    int maximum=parsed.item().item()==0?1:
                            ScalarItemStacks.builtin().effective(parsed.item(),ScalarItemStacks.Component.MAX_STACK_SIZE)
                                    instanceof ScalarItemStacks.NumberValue n?n.value():1;
                    if(parsed.count()>maximum)
                        return reply(true,true,"arguments.item.overstacked",text(calcite.world.StockItemData.name(parsed.item().item())),number(maximum));
                    if(parsed.item().item()!=0){
                        var items=ScalarItemStacks.builtin();
                        if(items.effective(parsed.item(),ScalarItemStacks.Component.MAX_DAMAGE) instanceof ScalarItemStacks.NumberValue max
                                &&items.effective(parsed.item(),ScalarItemStacks.Component.DAMAGE) instanceof ScalarItemStacks.NumberValue damage
                                &&items.effective(parsed.item(),ScalarItemStacks.Component.UNBREAKABLE)==null&&damage.value()>=max.value())
                            return reply(true,true,"arguments.item.malformed",
                                    text("Item stack damage "+max.value()+" was equal to or greater than maximum: "+max.value()));
                    }
                    known=new Stack(parsed.item().item(),parsed.count(),parsed.item().patch());
                    Stack replacement=known.item()==0?null:known;
                    if(replacement!=null)calcite.world.StockItemData.toSavedPlay(replacement);
                    modifier=old->replacement;
                    provider=List.of(new calcite.game.PlayerInventory.PickedStack<>(replacement,-1));
                }else return Optional.empty();
            }
            Tag shown=known!=null&&feedback?shownStack(known):null;
            var changed=new ArrayList<PreparedCohortService.Player>();
            int total=0;
            if(destinations.length==1){
                int slot=destinations[0];
                for(var p:targets){
                    boolean wrote=modify||known!=null?access.modifyItem(p.id(),slot,modifier)
                            :access.replaceCommandCopy(p.id(),slot,provider.getFirst());
                    if(wrote){changed.add(p);total++;}
                }
            }else if(modify){
                for(var p:targets){
                    int n=access.modifyItems(p.id(),destinations,modifier);
                    if(n>0){changed.add(p);total+=n;}
                }
            }else{
                // The native provider restarts at its first source for each player.
                // replace consumes each once, fill cycles (including empty entries),
                // override consumes each once then explicitly writes empty stacks.
                int count=operation.equals("replace")?Math.min(destinations.length,provider.size()):destinations.length;
                var writes=new ArrayList<calcite.game.PlayerInventory.PickedStack<Stack>>(count);
                for(int i=0;i<count;i++){
                    if(operation.equals("fill"))writes.add(provider.get(i%provider.size()));
                    else if(i<provider.size())writes.add(provider.get(i));
                    else writes.add(new calcite.game.PlayerInventory.PickedStack<>(null,-1));
                }
                var slots=count==destinations.length?destinations:java.util.Arrays.copyOf(destinations,count);
                var cut=List.copyOf(writes);
                for(var p:targets){
                    int n=access.replaceCommandCopies(p.id(),slots,cut);
                    if(n>0){changed.add(p);total+=n;}
                }
            }
            if(changed.isEmpty()){
                if(known!=null)return reply(true,true,"commands.item.target.failed.known_item",
                        text((known.item()==0?0:known.count())+" "+calcite.world.StockItemData.name(known.item())));
                return reply(true,true,"commands.item.target.failed");
            }
            if(!feedback)return Optional.of(List.of());
            String key="commands.item.entity."+(modify?"modify":"replace")+".success."+(changed.size()==1?"single":"multiple");
            var args=new ArrayList<TranslatableText.Argument>();
            if(changed.size()==1){args.add(number(total));args.add(text(changed.getFirst().name()));}
            else args.add(number(changed.size()));
            if(known!=null){key+=".known_item";args.add(new TranslatableText.Text(shown));}
            return reply(true,false,key,args.toArray(TranslatableText.Argument[]::new));
        }catch(StockGiveArguments.Failure invalid){
            return Optional.of(List.of(new PlayChatPresentation.SystemMessage(invalid.text(),false).encode()));
        }catch(StockPlayerSelectors.UnsupportedOption invalid){
            return unsupported(invalid.getMessage());
        }catch(IllegalArgumentException|StockBlockLoot.UnsupportedLoot invalid){
            return reply(true,true,"commands.generic.failed");
        }
    }

    /** Native range slots filtered by player_has_slot. Other slot-source expressions stay out. */
    private static int[] physicalRange(String name){
        int start,end;
        switch(name){
            case "hotbar.*"->{start=0;end=9;}
            case "inventory.*"->{start=9;end=36;}
            case "container.*"->{start=0;end=36;}
            default->{return null;}
        }
        int[] slots=new int[end-start];
        for(int i=0;i<slots.length;i++)slots[i]=start+i;
        return slots;
    }
    private static int copySlot(String name){
        if(name.equals("contents"))return 0;
        if(name.equals("player.cursor")||name.equals("horse.chest"))return 499;
        if(name.equals("armor.body"))return 105;
        if(name.equals("saddle"))return 106;
        if(name.matches("player\\.crafting\\.[0-3]"))return 500+name.charAt(name.length()-1)-'0';
        return slot(name);
    }

    /** Native shown_stack / stack_display_name for the known item in a replacement receipt. */
    private static Tag shownStack(Stack stack)throws IOException {
        var registry=ScalarItemStacks.builtin();
        var name=new java.util.LinkedHashMap<String,Tag>();
        var custom=registry.effective(stack,ScalarItemStacks.Component.CUSTOM_NAME);
        Tag hover=itemName(stack);
        if(custom instanceof calcite.wire.StockItemLabel label)hover=label.saved();
        else if(custom==null&&registry.effective(stack,ScalarItemStacks.Component.WRITTEN_BOOK) instanceof ScalarItemStacks.WrittenBook book
                &&!book.title().raw().isBlank())hover=new StringTag(book.title().raw());
        else if(custom==null&&registry.effective(stack,ScalarItemStacks.Component.WRITTEN_BOOK) instanceof calcite.wire.StockBookCodec.StyledBook book
                &&!book.title().raw().isBlank())hover=new StringTag(book.title().raw());
        name.put("text",new StringTag(""));
        name.put("extra",new ListTag(hover.type(),List.of(hover)));
        if(custom!=null)name.put("italic",new ByteTag((byte)1));
        var shown=new java.util.LinkedHashMap<String,Tag>();
        shown.put("translate",new StringTag("chat.square_brackets"));
        shown.put("with",new ListTag(10,List.of(new CompoundTag(name))));
        if(stack.item()==0)return new CompoundTag(shown);
        var rarity=registry.effective(stack,ScalarItemStacks.Component.RARITY);
        var rank=rarity instanceof ScalarItemStacks.ItemRarity r?r:ScalarItemStacks.ItemRarity.COMMON;
        var enchantments=registry.effective(stack,ScalarItemStacks.Component.ENCHANTMENTS);
        boolean enchanted=enchantments instanceof ScalarItemStacks.EnchantmentValue v&&!v.empty()
                ||enchantments instanceof calcite.wire.StockItemEnchantments.Levels l&&!l.entries().isEmpty();
        if(enchanted)rank=switch(rank){case COMMON,UNCOMMON->ScalarItemStacks.ItemRarity.RARE;case RARE,EPIC->ScalarItemStacks.ItemRarity.EPIC;};
        shown.put("color",new StringTag(switch(rank){case COMMON->"white";case UNCOMMON->"yellow";case RARE->"aqua";case EPIC->"light_purple";}));
        var fields=new java.util.LinkedHashMap<>(calcite.world.StockItemData.toSavedPlay(stack).children());
        if(stack.count()==1)fields.remove("count");
        fields.put("action",new StringTag("show_item"));
        shown.put("hover_event",new CompoundTag(fields));
        return new CompoundTag(shown);
    }

    private static Target target(StockCommandInput in,PreparedCohortService.Player source,
            List<PreparedCohortService.Player> players) {
        String kind=in.take();
        return switch(kind) {
            case "give" -> new Target(kind,select(in.take(),source,players),null,null,0,null);
            case "spawn" -> new Target(kind,List.of(),null,point(in,source),0,null);
            case "insert" -> new Target(kind,List.of(),in.position(source),null,0,null);
            case "replace" -> {
                String type=in.take();
                List<PreparedCohortService.Player> selected=List.of();
                BlockPos pos=null;
                if(type.equals("entity"))selected=select(in.take(),source,players);
                else if(type.equals("block"))pos=in.position(source);
                else throw new IllegalArgumentException("loot target");
                int slot=slot(in.take());
                Integer count=in.more()&&in.peek().matches("[0-9]+")?Integer.valueOf(in.take()):null;
                if(count!=null&&count<1)throw new IllegalArgumentException("slot count");
                yield new Target(type,selected,pos,null,slot,count);
            }
            default -> throw new IllegalArgumentException("loot target");
        };
    }
    private static List<PreparedCohortService.Player> select(String selector,PreparedCohortService.Player source,
            List<PreparedCohortService.Player> players) {
        if(!StockRecipeArguments.validSelector(selector))throw new IllegalArgumentException("selector");
        return StockPlayerSelectors.select(selector,source,players);
    }
    private static Drops source(StockCommandInput in,PreparedCohortService.Player source,
            List<PreparedCohortService.Player> players,PreparedCohortService.TicketedWorld world,
            PreparedCohortService.CommandAccess access)throws IOException {
        String kind=in.take();
        var loot=world.blockLoot().orElseThrow(()->new IllegalArgumentException("loot unavailable"));
        if(kind.equals("loot")){
            if(in.remaining()!=1)return null;
            var random=world.commandLootRandom(source.dimension()).orElseThrow(()->new IllegalArgumentException("level random unavailable"));
            return new Drops(loot.commandDrops(in.take(),random),null);
        }
        var random=world.commandLootRandom(source.dimension()).orElseGet(ThreadLocalRandom::current);
        if(kind.equals("mine")) {
            var pos=in.position(source);
            Stack tool=tool(in,source,access);
            var hooks=world.liveHooks(source.dimension()).orElseThrow(()->new IllegalArgumentException("world unavailable"));
            var state=hooks.world().state(pos);
            if(state.isEmpty())throw new IllegalArgumentException("unloaded block");
            String table=loot.tableName(state.getAsInt()).orElseThrow(()->new IllegalArgumentException("block has no loot table"));
            return new Drops(loot.drops(state.getAsInt(),tool,random,new StockBlockLoot.BlockContext(true,
                    (dx,dy,dz)->hooks.world().state(new calcite.game.BlockPos(pos.x()+dx,pos.y()+dy,pos.z()+dz)),
                    BLOCKS.hasBlockEntity(state.getAsInt())?hooks.world().blockEntity(pos):java.util.Optional.empty())),table);
        }
        if(kind.equals("fish")) {
            String table=in.take();
            in.position(source);
            Stack tool=tool(in,source,access);
            return new Drops(loot.namedDrops(table,tool,random),null);
        }
        if(kind.equals("kill")) {
            var selected=select(in.take(),source,players);
            if(selected.isEmpty())throw new IllegalArgumentException("entity unavailable");
            return new Drops(loot.namedDrops("minecraft:entities/player",null,random),"minecraft:entities/player");
        }
        return null;
    }
    private static Stack tool(StockCommandInput in,PreparedCohortService.Player source,
            PreparedCohortService.CommandAccess access)throws IOException {
        if(!in.more())return null;
        String token=in.take();
        if(token.equals("mainhand")||token.equals("offhand"))return access.commandHand(source.id(),token.equals("offhand")).orElse(null);
        var parsed=StockGiveArguments.parse("give @s "+token);
        if(parsed.count()!=1)throw new IllegalArgumentException("tool count");
        return parsed.item().item()==0?null:parsed.item();
    }
    private static int slot(String name) {
        return switch(name) {
            case "weapon","weapon.mainhand" -> 98;
            case "weapon.offhand" -> 99;
            case "armor.feet" -> 100;
            case "armor.legs" -> 101;
            case "armor.chest" -> 102;
            case "armor.head" -> 103;
            default -> {
                int dot=name.indexOf('.');
                if(dot<0)throw new IllegalArgumentException("slot");
                int n=Integer.parseInt(name.substring(dot+1));
                int value=switch(name.substring(0,dot)) {
                    case "container" -> n>=0&&n<54?n:-1;
                    case "hotbar" -> n>=0&&n<9?n:-1;
                    case "inventory" -> n>=0&&n<27?n+9:-1;
                    default -> -1;
                };
                if(value<0)throw new IllegalArgumentException("slot");
                yield value;
            }
        };
    }
    private static Vec3 point(StockCommandInput in,PreparedCohortService.Player source) {
        var p=source.motion().position();
        return new Vec3(axis(in.take(),p.x(),true),axis(in.take(),p.y(),false),axis(in.take(),p.z(),true));
    }
    private static double axis(String token,double origin,boolean center) {
        if(token.startsWith("^"))throw new IllegalArgumentException("local coordinate");
        double n=token.startsWith("~")?origin+(token.length()==1?0:Double.parseDouble(token.substring(1))):
                Double.parseDouble(token)+(center&&!token.contains(".")?.5:0);
        if(!Double.isFinite(n))throw new IllegalArgumentException("coordinate");
        return n;
    }
    private static StockStorageMenu storage(LivePlayWorld live,BlockPos pos)throws IOException {
        var state=live.state(pos);
        if(state.isEmpty())return null;
        String block=BLOCKS.commandText(state.getAsInt()).split("\\[",2)[0];
        var kind=switch(block) {
            case "minecraft:chest","minecraft:trapped_chest" -> StockStorageMenu.Kind.CHEST;
            case "minecraft:barrel" -> StockStorageMenu.Kind.BARREL;
            case "minecraft:hopper" -> StockStorageMenu.Kind.HOPPER;
            case "minecraft:dispenser" -> StockStorageMenu.Kind.DISPENSER;
            case "minecraft:dropper" -> StockStorageMenu.Kind.DROPPER;
            default -> block.endsWith("shulker_box")?StockStorageMenu.Kind.SHULKER:null;
        };
        return kind==null?null:new StockStorageMenu(live,List.of(pos),kind,null,true);
    }
    private static boolean insert(StockStorageMenu storage,Stack stack) {
        if(!storage.mayPlace(stack))return false;
        var registry=ScalarItemStacks.builtin();
        int max=registry.effective(stack,ScalarItemStacks.Component.MAX_STACK_SIZE) instanceof ScalarItemStacks.NumberValue n?n.value():1;
        int left=stack.count();
        for(int i=0;i<storage.size()&&left>0;i++) {
            Stack old=storage.slot(i);
            if(old==null||old.item()!=stack.item()||old.count()>=max)continue;
            boolean same=true;
            for(var component:ScalarItemStacks.Component.values())
                if(!java.util.Objects.equals(registry.effective(old,component),registry.effective(stack,component))) {same=false;break;}
            if(!same)continue;
            int n=Math.min(left,max-old.count());
            storage.set(i,new Stack(old.item(),old.count()+n,old.patch()));left-=n;
        }
        for(int i=0;i<storage.size()&&left>0;i++)if(storage.slot(i)==null) {
            int n=Math.min(left,max);storage.set(i,new Stack(stack.item(),n,stack.patch()));left-=n;
        }
        return left==0;
    }
    private static Tag itemName(Stack stack) {
        var registry=ScalarItemStacks.builtin();
        var custom=registry.effective(stack,ScalarItemStacks.Component.CUSTOM_NAME);
        var name=registry.effective(stack,ScalarItemStacks.Component.ITEM_NAME);
        if(custom instanceof ScalarItemStacks.ItemLiteral literal)return literal.saved();
        if(name instanceof ScalarItemStacks.ItemName n)return n.translated()?new TranslatableText(n.text()).toNbt():new StringTag(n.text());
        return new StringTag(registry.item(stack.item()).key());
    }
    private static Optional<List<byte[]>> unsupported(String reason)throws IOException {
        var text=new CompoundTag(Map.of("text",new StringTag(reason),"color",new StringTag("red")));
        return Optional.of(List.of(new PlayChatPresentation.SystemMessage(text,false).encode()));
    }
}
