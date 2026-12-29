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
    private record Target(String kind,List<PreparedCohortService.Player> players,BlockPos block,Vec3 point,int slot,Integer count,String selector){
        Target(String kind,List<PreparedCohortService.Player> players,BlockPos block,Vec3 point,int slot,Integer count){
            this(kind,players,block,point,slot,count,null);
        }
    }
    private record Drops(List<Stack> stacks,String table) {}
    record LootOutcome(boolean success,int result,List<byte[]> packets){}
    record BlockLootPlan(String kind,String coords,int slot,Integer count,String table){}
    record PlayerLootPlan(String kind,String selector,int slot,Integer count,String table){}

    public static Optional<List<byte[]>> execute(String command,int permission,boolean feedback,
            PreparedCohortService.Player source,List<PreparedCohortService.Player> players,
            PreparedCohortService.TicketedWorld world,PreparedCohortService.CommandAccess access)throws IOException {
        return execute(command,permission,feedback,source,players,world,access,null,false);
    }
    public static Optional<List<byte[]>> execute(String command,int permission,boolean feedback,
            PreparedCohortService.Player source,List<PreparedCohortService.Player> players,
            PreparedCohortService.TicketedWorld world,PreparedCohortService.CommandAccess access,
            StockScoreboardCommands board,boolean looseStock)throws IOException {
        if(permission<2||permission>4)return Optional.empty();
        if(command.startsWith("recipe give ")||command.startsWith("recipe take ")) {
            StockRecipeArguments.Parsed parsed;
            try { parsed=StockRecipeArguments.parse(command); }
            catch(IllegalArgumentException invalid) { return reply(true,true,"command.unknown.argument"); }
            List<PreparedCohortService.Player> targets;
            try { targets=StockPlayerSelectors.select(parsed.selector(),source,players); }
            catch(StockPlayerSelectors.UnsupportedOption invalid) { return unsupported(invalid.getMessage()); }
            if(targets.isEmpty())return reply(true,true,"argument.entity.notfound.player");
            int count=0,affected=0;String only=null;
            for(var target:new java.util.LinkedHashSet<>(targets)){
                int changed=access.editRecipes(List.of(target.id()),parsed.give(),parsed.key());
                if(changed<0)return reply(true,true,"argument.resource.not_found",text(parsed.key()),text("minecraft:recipe"));
                if(changed>0){count=Math.addExact(count,changed);affected++;only=target.name();}
            }
            String action=parsed.give()?"give":"take";
            if(affected==0)return reply(true,true,"commands.recipe."+action+".failed");
            return reply(feedback,false,"commands.recipe."+action+".success."+(affected==1?"single":"multiple"),
                    number(count),affected==1?text(only):number(affected));
        }
        if(command.equals("clear")||command.startsWith("clear "))return clear(command,feedback,source,players,world,access);
        if(command.startsWith("item "))return item(command,feedback,source,players,world,access,board,looseStock);
        if(!command.startsWith("loot "))return Optional.empty();
        var playerLoot=parsePlayerLoot(command,permission);
        if(playerLoot.isPresent())return Optional.of(playerLoot(playerLoot.orElseThrow(),source,players,world,access,feedback).packets());
        var in=new StockCommandInput(command);
        try {
            in.take();
            Target target=target(in,source,players);
            Drops drops=source(in,source,players,world,access);
            if(drops==null||in.more())return reply(true,true,"command.unknown.argument");
            if(target.selector!=null)target=new Target(target.kind,select(target.selector,source,players),target.block,target.point,target.slot,target.count);
            if(target.kind.equals("insert")||target.kind.equals("block"))
                return Optional.of(blockLootTarget(target,source.dimension(),drops,world,feedback).packets());
            if(target.kind.equals("give")||target.kind.equals("entity"))
                return Optional.of(playerLootTarget(target,drops,access,feedback).packets());
            int hits=0,last=-1;
            switch(target.kind) {
                case "spawn" -> {
                    var items=world.liveItems(source.dimension());
                    if(items.isEmpty())return reply(true,true,"commands.generic.failed");
                    var plan=items.orElseThrow().prepareCommandDrops(target.point,drops.stacks,ThreadLocalRandom.current());
                    if(plan.isEmpty())return reply(true,true,"argument.pos.unloaded");
                    plan.orElseThrow().commit();
                    hits=drops.stacks.size();
                    last=hits==1?0:-1;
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

    static Optional<PlayerLootPlan> parsePlayerLoot(String command,int permission){
        if(permission<2||permission>4||!command.startsWith("loot give ")&&!command.startsWith("loot replace entity "))return Optional.empty();
        try{
            var in=new StockCommandInput(command);in.take();String kind=in.take();
            if(kind.equals("replace")){if(!in.take().equals("entity"))return Optional.empty();kind="entity";}
            String selector=in.take();if(!StockRecipeArguments.validSelector(selector))return Optional.empty();
            int slot=0;Integer count=null;
            if(kind.equals("entity")){
                slot=lootEntitySlot(in.take());
                if(in.more()&&in.peek().matches("[0-9]+"))count=Integer.valueOf(in.take());
                if(count!=null&&count<1)return Optional.empty();
            }
            if(!in.take().equals("loot"))return Optional.empty();
            String table=in.take();if(in.more())return Optional.empty();
            return Optional.of(new PlayerLootPlan(kind,selector,slot,count,table));
        }catch(IllegalArgumentException invalid){return Optional.empty();}
    }
    private static int lootEntitySlot(String slotName){
        if(slotName.matches("enderchest\\.[0-9]+")){
            int n=Integer.parseInt(slotName.substring("enderchest.".length()));if(n>=0&&n<27)return 200+n;
            throw new IllegalArgumentException("ender slot");
        }
        return copySlot(slotName);
    }
    static LootOutcome playerLoot(PlayerLootPlan plan,PreparedCohortService.Player source,List<PreparedCohortService.Player> players,
            PreparedCohortService.TicketedWorld world,PreparedCohortService.CommandAccess access,boolean feedback)throws IOException{
        try{
            if(source==null||access==null)return lootFailure("commands.generic.failed");
            var loot=world.blockLoot().orElseThrow(()->new IllegalArgumentException("stock loot unavailable"));
            var random=world.commandLootRandom(source.dimension()).orElseThrow(()->new IllegalArgumentException("stock level random unavailable"));
            var drops=new Drops(loot.commandDrops(plan.table,random),null);
            // Native realizes the source drop cut before target resolution.
            var target=new Target(plan.kind,select(plan.selector,source,players),null,null,plan.slot,plan.count);
            return playerLootTarget(target,drops,access,feedback);
        }catch(StockPlayerSelectors.UnsupportedOption invalid){return new LootOutcome(false,0,unsupported(invalid.getMessage()).orElseThrow());}
        catch(IllegalArgumentException|StockBlockLoot.UnsupportedLoot invalid){return lootFailure("commands.generic.failed");}
    }
    private static LootOutcome playerLootTarget(Target target,Drops drops,PreparedCohortService.CommandAccess access,boolean feedback)throws IOException{
        if(target.players.isEmpty())return lootFailure(target.kind.equals("give")?"argument.entity.notfound.player":"argument.entity.notfound.entity");
        if(access==null)return lootFailure("commands.generic.failed");
        var ids=target.players.stream().map(PreparedCohortService.Player::id).toList();
        int hits=0,last=-1;
        if(target.kind.equals("give")){
            for(int i=0;i<drops.stacks.size();i++){
                int n=access.insertLoot(ids,drops.stacks.get(i));if(n>0)last=i;hits+=n;
            }
        }else{
            int count=target.count==null?drops.stacks.size():target.count;
            var receipt=access.replaceLootReceipt(ids,target.slot,count,drops.stacks);
            hits=receipt.hits();last=receipt.lastDrop();
        }
        return lootSuccess(drops,hits,last,feedback);
    }
    private static LootOutcome lootSuccess(Drops drops,int hits,int last,boolean feedback)throws IOException{
        String suffix=drops.table==null?"":"_with_table";
        if(hits==1&&last>=0&&last<=drops.stacks.size()){
            Stack stack=last<drops.stacks.size()?drops.stacks.get(last):new Stack(0,1,List.of());
            var args=new ArrayList<TranslatableText.Argument>();
            args.add(number(last<drops.stacks.size()?stack.count():0));args.add(new TranslatableText.Text(shownStack(stack)));
            if(drops.table!=null)args.add(text(drops.table));
            return new LootOutcome(true,hits,reply(feedback,false,"commands.drop.success.single"+suffix,args.toArray(TranslatableText.Argument[]::new)).orElseThrow());
        }
        return new LootOutcome(true,hits,(drops.table==null?reply(feedback,false,"commands.drop.success.multiple",number(hits)):
                reply(feedback,false,"commands.drop.success.multiple_with_table",number(hits),text(drops.table))).orElseThrow());
    }

    /** Typed table source for the exact block destinations. The named/inline
     * table compiler and level RNG are the existing stock command owners. */
    static Optional<BlockLootPlan> parseBlockLoot(String command,int permission)throws IOException{
        // The projected generic parser still cannot consume resource-or-inline
        // loot tables. Use the same exact bounded stock tokens and existing
        // complete table compiler as the production loot path.
        if(permission<2||permission>4||!command.startsWith("loot insert ")&&!command.startsWith("loot replace block "))return Optional.empty();
        try{
            var in=new StockCommandInput(command);in.take();String kind=in.take();
            if(kind.equals("replace")){if(!in.take().equals("block"))return Optional.empty();kind="block";}
            String coords=String.join(" ",in.take(),in.take(),in.take());int slot=0;Integer count=null;
            if(kind.equals("block")){
                slot=slot(in.take());if(in.more()&&in.peek().matches("[0-9]+"))count=Integer.valueOf(in.take());
                if(count!=null&&count<1)return Optional.empty();
            }
            if(!in.take().equals("loot"))return Optional.empty();
            String table=in.take();if(in.more())return Optional.empty();
            return Optional.of(new BlockLootPlan(kind,coords,slot,count,table));
        }catch(IllegalArgumentException invalid){return Optional.empty();}
    }
    static LootOutcome blockLoot(BlockLootPlan plan,StockCommandPose pose,PreparedCohortService.TicketedWorld world,boolean feedback)throws IOException{
        var in=new StockCommandInput(plan.coords);var at=in.position(pose);
        if(in.more())throw new IllegalArgumentException("loot block coordinates");
        try{
            var loot=world.blockLoot().orElseThrow(()->new IllegalArgumentException("stock loot unavailable"));
            var random=world.commandLootRandom(pose.dimension()).orElseThrow(()->new IllegalArgumentException("stock level random unavailable"));
            var drops=new Drops(loot.commandDrops(plan.table,random),null);
            return blockLootTarget(new Target(plan.kind,List.of(),at,null,plan.slot,plan.count),pose.dimension(),drops,world,feedback);
        }catch(IllegalArgumentException|StockBlockLoot.UnsupportedLoot invalid){
            return lootFailure("commands.generic.failed");
        }
    }
    private static LootOutcome lootFailure(String key,TranslatableText.Argument... args)throws IOException{
        return new LootOutcome(false,0,reply(true,true,key,args).orElseThrow());
    }
    private static LootOutcome lootIndexFailure(int slot,int size)throws IOException{
        var message=new java.util.LinkedHashMap<String,Tag>(new TranslatableText("command.failed").toNbt().children());
        message.put("hover_event",new CompoundTag(Map.of("action",new StringTag("show_text"),"value",new StringTag("Index "+slot+" out of bounds for length "+size))));
        var red=new CompoundTag(Map.of("text",new StringTag(""),"color",new StringTag("red"),"extra",new ListTag(10,List.of(new CompoundTag(message)))));
        return new LootOutcome(false,0,List.of(new PlayChatPresentation.SystemMessage(red,false).encode()));
    }
    /** Native distribute_to_container: one forward slot loop, first empty
     * takes what fits and ends; an equal full stack still counts as changed.
     * Merge saves without setItem's changed hook, then one final touch. */
    private static boolean distributeLoot(LiveSimulationHooks hooks,BlockPos pos,Stack stack)throws IOException{
        var storage=commandBlockStorage(hooks,pos,false);int max=maxLootStack(stack),left=stack.count();
        if(left<=0||max<1||calcite.world.StockItemData.encodingError(stack)!=null)return false;
        boolean changed=false;
        for(int i=0;i<storage.size()&&left>0;i++){
            if(i>0)storage=commandBlockStorage(hooks,pos,false);
            var rest=new Stack(stack.item(),left,stack.patch());
            if(!storage.acceptsLoot(i,rest))continue;
            var old=storage.slot(i);
            if(old==null){
                var put=new Stack(stack.item(),Math.min(left,Math.min(max,99)),stack.patch());
                if(commandBlockWrite(storage,i,put)){changed=true;break;}
            }else if(old.count()<=maxLootStack(old)&&sameLootComponents(old,rest)){
                int n=Math.min(left,max-old.count());
                if(n<0)continue;
                var merged=new Stack(old.item(),old.count()+n,old.patch());
                if(storage.mergeLoot(i,merged)){left-=n;changed=true;}
            }
        }
        if(changed)storage.touchLoot();
        return changed;
    }
    static boolean sameLootComponents(Stack a,Stack b)throws IOException{
        if(a==null||b==null||a.item()!=b.item())return a==b;
        var x=calcite.world.StockItemData.toSavedPlay(a);var y=calcite.world.StockItemData.toSavedPlay(b);
        if(x==null||y==null)return false;
        var first=x.children().get("components");var second=y.children().get("components");
        var m=first instanceof CompoundTag c?c.children():Map.<String,Tag>of();
        var n=second instanceof CompoundTag c?c.children():Map.<String,Tag>of();
        return m.equals(n);
    }
    private static int maxLootStack(Stack stack){
        return ScalarItemStacks.builtin().effective(stack,ScalarItemStacks.Component.MAX_STACK_SIZE) instanceof ScalarItemStacks.NumberValue n?n.value():1;
    }
    private static LootOutcome blockLootTarget(Target target,String dimension,Drops drops,PreparedCohortService.TicketedWorld world,boolean feedback)throws IOException{
        try{
            var hooks=loadedItemBlock(world,dimension,target.block);var storage=commandBlockStorage(hooks,target.block,false);
            int hits=0,last=-1;
            if(target.kind.equals("insert")){
                for(int i=0;i<drops.stacks.size();i++)if(distributeLoot(hooks,target.block,drops.stacks.get(i))){hits++;last=i;}
            }else{
                int size=storage.size(),start=target.slot;if(start<0||start>=size)return lootFailure("commands.item.target.no_such_slot",number(start));
                int count=target.count==null?drops.stacks.size():target.count;
                for(int i=0;i<count;i++){
                    Stack put=i<drops.stacks.size()?drops.stacks.get(i):null;
                    long at=(long)start+i;
                    if(at>=size){
                        // Native furnace's canPlaceItem may reject an
                        // out-of-range fuel-like slot before setItem throws.
                        if(storage.refusesMissingLootSlot(put)){if(i>=drops.stacks.size())break;continue;}
                        return lootIndexFailure((int)Math.min(Integer.MAX_VALUE,at),size);
                    }
                    if(i>0)storage=commandBlockStorage(hooks,target.block,false);
                    if(storage.acceptsLoot((int)at,put)&&commandBlockWrite(storage,(int)at,put)){hits++;last=i;}
                }
            }
            return lootSuccess(drops,hits,last,feedback);
        }catch(BlockItemFailure invalid){return lootFailure(invalid.key,invalid.args);}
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
            PreparedCohortService.CommandAccess access,StockScoreboardCommands board,boolean looseStock)throws IOException {
        var in=new StockCommandInput(command);
        try{
            in.take();
            String operation=in.take();
            if(!java.util.Set.of("modify","replace","fill","override").contains(operation))return Optional.empty();
            boolean modify=operation.equals("modify");
            String targetKind=in.take();
            List<PreparedCohortService.Player> targets=List.of();
            List<StockResidentPick> looseTargets=null;
            BlockPos blockTarget=null;LiveSimulationHooks targetHooks=null;
            if(targetKind.equals("entity")){
                String selector=in.take();
                if(looseStock&&StockExecuteCommand.looseItemSelector(selector)){
                    looseTargets=StockExecuteCommand.looseItemPicks(selector,source,world,board).orElseThrow(IllegalArgumentException::new);
                    if(looseTargets.isEmpty())return reply(true,true,"argument.entity.notfound.entity");
                }else{
                    targets=select(selector,source,players);
                    if(targets.isEmpty())return reply(true,true,"argument.entity.notfound.entity");
                }
            }else if(targetKind.equals("block")){
                blockTarget=in.position(source);
                targetHooks=loadedItemBlock(world,source.dimension(),blockTarget);
            }else return Optional.empty();
            String slotName=in.take();
            int[] destinations=blockTarget==null&&looseTargets==null?playerItemRange(slotName):null;
            if(looseTargets!=null&&!looseContents(slotName))return reply(true,true,"commands.item.target.no_such_slot",text(slotName));
            if(blockTarget==null&&looseTargets==null&&destinations==null){
                if(slotName.equals("armor.*"))return reply(true,true,"commands.generic.failed");
                int slot=slotName.equals("player.cursor")||slotName.equals("horse.chest")?499:
                        slotName.matches("player\\.crafting\\.[0-3]")?copySlot(slotName):slot(slotName);
                if(!(slot>=0&&slot<36||slot>=98&&slot<=103||slot==499||slot>=500&&slot<504))
                    return reply(true,true,"commands.item.target.no_such_slot",text(slotName));
                destinations=new int[]{slot};
            }
            java.util.function.UnaryOperator<Stack> modifier=null;
            List<calcite.game.PlayerInventory.PickedStack<Stack>> provider=null;
            Stack known=null;
            if(modify){
                if(in.remaining()!=1)return reply(true,true,"command.unknown.argument");
                var loot=world.blockLoot().orElseThrow(()->new IllegalArgumentException("loot unavailable"));
                var compiled=loot.selectedCommandModifier(in.take());
                var random=world.commandLootRandom(source.dimension()).orElseThrow(()->new IllegalArgumentException("level random unavailable"));
                modifier=old->compiled.apply(old,random);
            }else{
                String method=in.take();
                if(method.equals("from")){
                    String sourceKind=in.take();
                    List<PreparedCohortService.Player> sources=List.of();
                    List<StockResidentPick> looseSources=null;
                    BlockPos blockSource=null;LiveSimulationHooks sourceHooks=null;
                    if(sourceKind.equals("entity")){
                        String selector=in.take();
                        if(looseStock&&StockExecuteCommand.looseItemSelector(selector)){
                            looseSources=StockExecuteCommand.looseItemPicks(selector,source,world,board).orElseThrow(IllegalArgumentException::new);
                            if(looseSources.isEmpty())return reply(true,true,"argument.entity.notfound.entity");
                        }else{
                            sources=select(selector,source,players);
                            if(sources.isEmpty())return reply(true,true,"argument.entity.notfound.entity");
                        }
                    }else if(sourceKind.equals("block")){
                        blockSource=in.position(source);
                        sourceHooks=loadedItemBlock(world,source.dimension(),blockSource);
                    }else return Optional.empty();
                    String sourceSlotName=in.take();
                    if(in.remaining()>1)return reply(true,true,"command.unknown.argument");
                    StockBlockLoot.CommandModifier change=null;
                    java.util.random.RandomGenerator random=null;
                    if(in.more()){
                        var loot=world.blockLoot().orElseThrow(()->new IllegalArgumentException("loot unavailable"));
                        change=loot.selectedCommandModifier(in.take());
                        random=world.commandLootRandom(source.dimension()).orElseThrow(()->new IllegalArgumentException("level random unavailable"));
                    }
                    // Native items_from reads every source before any destination writes.
                    // An empty source is a copied empty stack, not a missing slot.
                    var copies=new ArrayList<calcite.game.PlayerInventory.PickedStack<Stack>>();
                    if(blockSource!=null){
                        var storage=commandBlockStorage(sourceHooks,blockSource,true);
                        int[] from=blockRange(sourceSlotName,storage.size());
                        if(from.length==0)return reply(true,true,"commands.item.source.no_such_slot",text(sourceSlotName));
                        for(int slot:from){
                            Stack stack=storage.slot(slot);
                            // A block's stack-local selected bundle item is not yet owned by
                            // this projection. Never claim to copy a potentially marked bundle.
                            if(stack!=null&&ScalarItemStacks.builtin().effective(stack,ScalarItemStacks.Component.BUNDLE_CONTENTS)
                                    instanceof ScalarItemStacks.BundleValue bundle&&!bundle.contents().isEmpty())
                                return reply(true,true,"commands.generic.failed");
                            copies.add(new calcite.game.PlayerInventory.PickedStack<>(stack,-1));
                        }
                    }else if(looseSources!=null){
                        if(!looseContents(sourceSlotName))return reply(true,true,"commands.item.source.no_such_slot",text(sourceSlotName));
                        for(var pick:looseSources)copies.add(looseOwner(world,pick).readCommandItem(pick).orElseThrow(IllegalArgumentException::new));
                    }else{
                        int[] from=playerItemRange(sourceSlotName);
                        if(from==null)from=new int[]{copySlot(sourceSlotName)};
                        for(var player:sources)for(int slot:from){
                            var read=access.readCommandCopy(player.id(),slot);
                            if(read.isEmpty())return reply(true,true,"commands.item.source.no_such_slot",text(sourceSlotName));
                            copies.add(read.orElseThrow());
                        }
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
            if(blockTarget!=null){
                var storage=commandBlockStorage(targetHooks,blockTarget,false);
                int[] slots=blockRange(slotName,storage.size());
                if(slots.length==0)return reply(true,true,"commands.item.target.no_such_slot",text(slotName));
                int count=modify?slots.length:providerCount(operation,slots.length,provider.size());
                int total=0;
                // Native put_slot saves/touches this container part per accepted slot.
                // Refresh between slots so comparator-driven changes are not overwritten.
                for(int i=0;i<count;i++){
                    if(i>0)storage=commandBlockStorage(targetHooks,blockTarget,false);
                    int slot=slots[i];
                    if(slot>=storage.size())continue;
                    var copy=modify?new calcite.game.PlayerInventory.PickedStack<>(modifier.apply(storage.slot(slot)),-1):
                            providerNext(operation,provider,i);
                    if(copy.index()>=0)continue; // external stack-local pick owner is out of scope
                    if(!commandBlockWrite(storage,slot,copy.stack()))continue;
                    total++;
                }
                if(total==0)return itemFailed(known);
                var args=new ArrayList<TranslatableText.Argument>();
                args.add(number(total));args.add(number(blockTarget.x()));args.add(number(blockTarget.y()));args.add(number(blockTarget.z()));
                if(shown!=null)args.add(new TranslatableText.Text(shown));
                return reply(feedback,false,"commands.item.block."+(modify?"modify":"replace")+".success"+(known!=null?".known_item":""),
                        args.toArray(TranslatableText.Argument[]::new));
            }
            if(looseTargets!=null){
                var changed=new ArrayList<StockResidentPick>();
                // Resolve actual held rows and existing presentation before touching.
                for(var pick:looseTargets){
                    var live=looseOwner(world,pick);
                    var actor=live.commandItemActor(pick).orElseThrow(IllegalArgumentException::new);
                    if(board!=null)board.residentActorDisplay(actor);
                }
                for(var pick:looseTargets){
                    var live=looseOwner(world,pick);
                    var copy=modify?new calcite.game.PlayerInventory.PickedStack<>(modifier.apply(
                            live.readCommandItem(pick).orElseThrow(IllegalArgumentException::new).stack()),-1):provider.getFirst();
                    // Native feedback uses the item's post-write name. Refuse
                    // an unavailable dynamic name before publishing this row.
                    if(feedback&&live.commandItemActor(pick,copy.stack()).isEmpty())continue;
                    if(live.replaceCommandItem(pick,copy))changed.add(pick);
                }
                if(changed.isEmpty())return itemFailed(known);
                if(!feedback)return Optional.of(List.of());
                String key="commands.item.entity."+(modify?"modify":"replace")+".success."+(changed.size()==1?"single":"multiple");
                var args=new ArrayList<TranslatableText.Argument>();
                args.add(number(changed.size()));
                if(changed.size()==1){
                    var pick=changed.getFirst();var actor=looseOwner(world,pick).commandItemActor(pick).orElseThrow(IllegalArgumentException::new);
                    args.add(new TranslatableText.Text(board==null?actor.bareDisplay():board.residentActorDisplay(actor)));
                }
                if(known!=null){key+=".known_item";args.add(new TranslatableText.Text(shown));}
                return reply(true,false,key,args.toArray(TranslatableText.Argument[]::new));
            }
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
                int count=providerCount(operation,destinations.length,provider.size());
                var writes=new ArrayList<calcite.game.PlayerInventory.PickedStack<Stack>>(count);
                for(int i=0;i<count;i++)writes.add(providerNext(operation,provider,i));
                var slots=count==destinations.length?destinations:java.util.Arrays.copyOf(destinations,count);
                var cut=List.copyOf(writes);
                for(var p:targets){
                    int n=access.replaceCommandCopies(p.id(),slots,cut);
                    if(n>0){changed.add(p);total+=n;}
                }
            }
            if(changed.isEmpty())return itemFailed(known);
            if(!feedback)return Optional.of(List.of());
            String key="commands.item.entity."+(modify?"modify":"replace")+".success."+(changed.size()==1?"single":"multiple");
            var args=new ArrayList<TranslatableText.Argument>();
            if(changed.size()==1){args.add(number(total));args.add(text(changed.getFirst().name()));}
            else args.add(number(changed.size()));
            if(known!=null){key+=".known_item";args.add(new TranslatableText.Text(shown));}
            return reply(true,false,key,args.toArray(TranslatableText.Argument[]::new));
        }catch(BlockItemFailure invalid){
            return reply(true,true,invalid.key,invalid.args);
        }catch(StockGiveArguments.Failure invalid){
            return Optional.of(List.of(new PlayChatPresentation.SystemMessage(invalid.text(),false).encode()));
        }catch(StockPlayerSelectors.UnsupportedOption invalid){
            return unsupported(invalid.getMessage());
        }catch(IllegalArgumentException|StockBlockLoot.UnsupportedLoot invalid){
            return reply(true,true,"commands.generic.failed");
        }
    }

    private static boolean looseContents(String name){
        var range=physicalRange(name);if(range!=null)return java.util.Arrays.stream(range).anyMatch(n->n==0);
        try{return copySlot(name)==0;}catch(IllegalArgumentException invalid){return false;}
    }
    private static LiveItemEntities looseOwner(PreparedCohortService.TicketedWorld world,StockResidentPick pick)throws IOException{
        return world.liveItems(pick.dimension()).orElseThrow(IllegalArgumentException::new);
    }
    private static Optional<List<byte[]>> itemFailed(Stack known)throws IOException {
        return known==null?reply(true,true,"commands.item.target.failed"):
                reply(true,true,"commands.item.target.failed.known_item",
                        text((known.item()==0?0:known.count())+" "+calcite.world.StockItemData.name(known.item())));
    }
    private static int providerCount(String operation,int destinations,int sources){
        return operation.equals("replace")?Math.min(destinations,sources):destinations;
    }
    private static calcite.game.PlayerInventory.PickedStack<Stack> providerNext(String operation,
            List<calcite.game.PlayerInventory.PickedStack<Stack>> provider,int i){
        if(operation.equals("fill"))return provider.get(i%provider.size());
        return i<provider.size()?provider.get(i):new calcite.game.PlayerInventory.PickedStack<>(null,-1);
    }
    private static final class BlockItemFailure extends RuntimeException {
        final String key;final TranslatableText.Argument[] args;
        BlockItemFailure(String key,TranslatableText.Argument... args){this.key=key;this.args=args;}
    }
    private static LiveSimulationHooks loadedItemBlock(PreparedCohortService.TicketedWorld world,String dimension,BlockPos pos)throws IOException{
        var hooks=world.liveHooks(dimension).orElseThrow(()->new BlockItemFailure("argument.pos.unloaded"));
        if(hooks.world().state(pos).isEmpty())throw new BlockItemFailure("argument.pos.unloaded");
        return hooks;
    }
    /** Ordinary resolved container part. Other actual block entities are not
     * misreported as non-containers just because their native owner is not ported.
     */
    private interface CommandBlockStorage {
        int size();
        Stack slot(int n);
        boolean write(int n,Stack stack)throws IOException;
        boolean acceptsLoot(int n,Stack stack);
        boolean mergeLoot(int n,Stack stack)throws IOException;
        void touchLoot();
        default boolean refusesMissingLootSlot(Stack stack){return false;}
    }
    private static CommandBlockStorage commandBlockStorage(LiveSimulationHooks hooks,BlockPos pos,boolean source)throws IOException {
        var live=hooks.world();var state=live.state(pos);
        if(state.isEmpty())throw new BlockItemFailure("argument.pos.unloaded");
        String block=BLOCKS.blockName(BLOCKS.blockType(state.getAsInt()));
        var station=switch(block){
            case "minecraft:furnace"->StockStationMenu.Kind.FURNACE;
            case "minecraft:blast_furnace"->StockStationMenu.Kind.BLAST_FURNACE;
            case "minecraft:smoker"->StockStationMenu.Kind.SMOKER;
            case "minecraft:brewing_stand"->StockStationMenu.Kind.BREWING_STAND;
            default->null;
        };
        if(station!=null){
            var stations=hooks.stations();
            var menu=stations.commandMenu(pos,station).orElseThrow(()->new BlockItemFailure("commands.generic.failed"));
            return new CommandBlockStorage(){
                public int size(){return menu.size();}
                public Stack slot(int n){return menu.slot(n);}
                public boolean write(int n,Stack stack)throws IOException{return stations.commandSet(pos,menu,n,stack);}
                private boolean fuel(Stack stack){
                    if(stack==null)return false;
                    return ScalarItemStacks.builtin().effective(stack,ScalarItemStacks.Component.COOKING_FUEL)!=null||
                            calcite.world.StockItemData.name(stack.item()).equals("minecraft:bucket")&&
                            (menu.slot(1)==null||!calcite.world.StockItemData.name(menu.slot(1).item()).equals("minecraft:bucket"));
                }
                public boolean acceptsLoot(int n,Stack stack){
                    if(menu.kind().furnace())return n==0||n==1&&fuel(stack);
                    return stack!=null&&menu.mayPlace(n,stack)&&(n>=3||menu.slot(n)==null);
                }
                public boolean refusesMissingLootSlot(Stack stack){return menu.kind().furnace()&&!fuel(stack);}
                public boolean mergeLoot(int n,Stack stack)throws IOException{return stations.commandMerge(pos,menu,n,stack);}
                public void touchLoot(){hooks.blocks().analogChanged(pos);}
            };
        }
        var kind=switch(block){
            case "minecraft:chest","minecraft:trapped_chest"->StockStorageMenu.Kind.CHEST;
            case "minecraft:barrel"->StockStorageMenu.Kind.BARREL;
            case "minecraft:hopper"->StockStorageMenu.Kind.HOPPER;
            case "minecraft:dispenser"->StockStorageMenu.Kind.DISPENSER;
            case "minecraft:dropper"->StockStorageMenu.Kind.DROPPER;
            default->block.endsWith("shulker_box")?StockStorageMenu.Kind.SHULKER:null;
        };
        if(kind==null){
            if(live.blockEntity(pos).isPresent())throw new BlockItemFailure("commands.generic.failed");
            throw new BlockItemFailure("commands.item."+(source?"source":"target")+".not_a_container",
                    number(pos.x()),number(pos.y()),number(pos.z()));
        }
        try{
            var menu=new StockStorageMenu(live,List.of(pos),kind,null,true);
            if(!menu.admitsCommandItems())throw new BlockItemFailure("commands.generic.failed");
            return new CommandBlockStorage(){
                public int size(){return menu.size();}
                public Stack slot(int n){return menu.slot(n);}
                public boolean write(int n,Stack stack)throws IOException{
                    if(!menu.writeCommandItem(n,stack))return false;
                    // Native hopper setItem saves without touching its comparator.
                    if(kind!=StockStorageMenu.Kind.HOPPER)hooks.blocks().analogChanged(pos);
                    return true;
                }
                public boolean acceptsLoot(int n,Stack stack){return stack==null||menu.mayPlace(stack);}
                public boolean mergeLoot(int n,Stack stack)throws IOException{return menu.writeCommandItem(n,stack);}
                public void touchLoot(){hooks.blocks().analogChanged(pos);}
            };
        }catch(calcite.wire.ProtocolException unsupported){throw new BlockItemFailure("commands.generic.failed");}
    }
    /** The block owner has only its half/part slots, not the player's inventory range. */
    private static int[] blockRange(String name,int size){
        var ids=physicalRange(name);
        if(ids==null)ids=new int[]{copySlot(name)};
        return java.util.Arrays.stream(ids).filter(id->id>=0&&id<size).toArray();
    }
    private static boolean commandBlockWrite(CommandBlockStorage storage,int slot,Stack stack)throws IOException{
        if(stack!=null){
            var items=ScalarItemStacks.builtin();
            int maximum=items.effective(stack,ScalarItemStacks.Component.MAX_STACK_SIZE) instanceof ScalarItemStacks.NumberValue n?n.value():1;
            if(maximum<1||stack.count()<1)return false;
            int count=Math.min(stack.count(),Math.min(99,maximum));
            if(count!=stack.count())stack=new Stack(stack.item(),count,stack.patch());
            if(calcite.world.StockItemData.encodingError(stack)!=null)return false;
            try{if(calcite.world.StockItemData.toSavedPlay(stack)==null)return false;}
            catch(calcite.wire.ProtocolException|IllegalArgumentException invalid){return false;}
        }
        return storage.write(slot,stack);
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
    private static int[] playerItemRange(String name){
        return switch(name){
            case "weapon.*"->new int[]{98,99};
            case "player.crafting.*"->new int[]{500,501,502,503};
            default->physicalRange(name);
        };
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
            case "give" -> {
                String selector=in.take();if(!StockRecipeArguments.validSelector(selector))throw new IllegalArgumentException("selector");
                yield new Target(kind,List.of(),null,null,0,null,selector);
            }
            case "spawn" -> new Target(kind,List.of(),null,point(in,source),0,null);
            case "insert" -> new Target(kind,List.of(),in.position(source),null,0,null);
            case "replace" -> {
                String type=in.take();
                String selector=null;
                BlockPos pos=null;
                if(type.equals("entity")){selector=in.take();if(!StockRecipeArguments.validSelector(selector))throw new IllegalArgumentException("selector");}
                else if(type.equals("block"))pos=in.position(source);
                else throw new IllegalArgumentException("loot target");
                int slot=type.equals("entity")?lootEntitySlot(in.take()):slot(in.take());
                Integer count=in.more()&&in.peek().matches("[0-9]+")?Integer.valueOf(in.take()):null;
                if(count!=null&&count<1)throw new IllegalArgumentException("slot count");
                yield new Target(type,List.of(),pos,null,slot,count,selector);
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
