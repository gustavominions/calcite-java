package calcite.runtime;

import calcite.command.StockPlayerSelectors;
import calcite.command.StockItemTest;
import calcite.wire.ScalarItemStacks.Stack;
import java.util.function.Function;
import java.util.function.Predicate;
import calcite.game.AuthoritativeMovement;
import calcite.game.BlockPos;
import calcite.game.Vec3;
import calcite.world.VanillaWorldRegistries;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

import static calcite.runtime.StockCommandFeedback.*;

/** Execute modifiers evaluated on the world owner. Each branch retains the caller's permission. */
public final class StockExecuteCommand {
    private StockExecuteCommand() {}
    private static final int MAX_BRANCHES=1024, MAX_MODIFIERS=64, MAX_NESTING=16;
    private static final Set<String> DIMENSIONS=Set.of("minecraft:overworld","minecraft:the_nether","minecraft:the_end");
    private static final VanillaWorldRegistries BLOCKS=VanillaWorldRegistries.v26_4_1();
    /** Names already handled by execute in, limited to levels presently owned.
     * Lookup only: no chunk ticket, generation or transfer is requested. */
    public static List<String> completionDimensions(PreparedCohortService.TicketedWorld world) {
        if(world==null)return List.of();
        var names=new ArrayList<String>(DIMENSIONS.size());
        for(String dimension:DIMENSIONS) {
            try {if(world.level(dimension)!=null)names.add(dimension);}
            catch(IOException|IllegalArgumentException|IllegalStateException unavailable) { /* not owned */ }
        }
        names.sort(String::compareTo);
        return List.copyOf(names);
    }

    /** Existing read-only loot resolver. Missing/unknown tags are refused, never empty matches. */
    public static Set<Integer> completionEnchantmentTagIds(PreparedCohortService.TicketedWorld world,String name){
        if(world==null)throw new IllegalArgumentException("unowned enchantment tag");
        try{return world.blockLoot().orElseThrow(IllegalArgumentException::new).enchantmentTagIds(name);}
        catch(StockBlockLoot.UnsupportedLoot unavailable){throw new IllegalArgumentException(unavailable);}
    }

    @FunctionalInterface public interface Dispatcher {
        Optional<List<byte[]>> run(String command,PreparedCohortService.Player source,
                List<PreparedCohortService.Player> players)throws IOException;
    }
    private record Context(PreparedCohortService.Player actor,String dimension,Vec3 pos,
                           AuthoritativeMovement.Angles facing,boolean eyes) {
        PreparedCohortService.Player source() {
            if(actor==null)return null;
            var m=actor.motion();
            var p=m.physics();
            var physics=new AuthoritativeMovement.Physics(pos,p.velocity(),p.onGround(),p.horizontalCollision(),
                    p.verticalCollision(),p.verticalBelow(),p.supportingBlock(),p.blockless());
            var motion=new AuthoritativeMovement.Snapshot(physics,facing,m.profile(),m.firstGood(),m.lastGood(),
                    m.knownMovement(),m.tick(),m.movePackets(),m.knownPackets(),m.floating(),m.floatingTicks(),
                    m.loaded(),m.awaitingTeleport());
            return new PreparedCohortService.Player(actor.id(),actor.name(),actor.entity(),dimension,motion,
                    actor.level(),actor.food(),actor.saturation(),actor.selectedSlot(),actor.health(),actor.connection(),anchorLift());
        }
        StockCommandPose pose(){return new StockCommandPose(dimension,pos,facing,anchorLift());}
        double anchorLift() {
            return eyes?actor.motion().profile().body().pose().eyeHeight(actor.motion().profile().body().scale()):0;
        }
        Context actor(PreparedCohortService.Player p){return new Context(p,dimension,pos,facing,eyes);}
        Context at(PreparedCohortService.Player p){return new Context(actor,p.dimension(),p.motion().position(),p.motion().facing(),eyes);}
    }
    private record ItemQuery(int[] slots,Predicate<Stack> predicate) {}
    private record StopwatchQuery(String id,StockStopwatchCommand.Range range) {}
    private record Op(String kind,List<String> args,ItemQuery itemQuery,StopwatchQuery stopwatch,
                      StockDataCommands.StorageQuery storage,StockDataCommands.StoreQuery store,
                      StockBlockLoot.SelectedLensPredicate predicate) {
        Op(String kind,List<String> args){this(kind,args,null,null,null,null,null);}
        Op(String kind,List<String> args,ItemQuery itemQuery){this(kind,args,itemQuery,null,null,null,null);}
        Op(String kind,List<String> args,StopwatchQuery stopwatch){this(kind,args,null,stopwatch,null,null,null);}
        Op(String kind,List<String> args,StockDataCommands.StorageQuery storage){this(kind,args,null,null,storage,null,null);}
        Op(String kind,List<String> args,StockDataCommands.StoreQuery store){this(kind,args,null,null,null,store,null);}
        Op(String kind,List<String> args,StockBlockLoot.SelectedLensPredicate predicate){this(kind,args,null,null,null,null,predicate);}
    }
    private record Plan(List<Op> ops,String command,Plan nested) {}
    private static final class Budget {
        int branches;
        private StockPlayerSelectors.Cut selectors;
        StockPlayerSelectors.Cut selectors(List<PreparedCohortService.Player> players){
            if(selectors==null)selectors=new StockPlayerSelectors.Cut(players);
            return selectors;
        }
    }

    /** Empty means the command is outside the supported grammar. */
    public static Optional<List<byte[]>> execute(String command,int permission,boolean feedback,
            PreparedCohortService.Player source,List<PreparedCohortService.Player> players,
            PreparedCohortService.TicketedWorld world,Dispatcher dispatcher)throws IOException {
        return execute(command,permission,feedback,source,players,world,null,dispatcher);
    }
    public static Optional<List<byte[]>> execute(String command,int permission,boolean feedback,
            PreparedCohortService.Player source,List<PreparedCohortService.Player> players,
            PreparedCohortService.TicketedWorld world,PreparedCohortService.CommandAccess access,Dispatcher dispatcher)throws IOException {
        return execute(command,permission,feedback,source,players,world,access,null,dispatcher);
    }
    public static Optional<List<byte[]>> execute(String command,int permission,boolean feedback,
            PreparedCohortService.Player source,List<PreparedCohortService.Player> players,
            PreparedCohortService.TicketedWorld world,PreparedCohortService.CommandAccess access,
            StockDataCommands storage,Dispatcher dispatcher)throws IOException {
        return execute(command,permission,feedback,source,players,world,access,storage,null,dispatcher);
    }
    public static Optional<List<byte[]>> execute(String command,int permission,boolean feedback,
            PreparedCohortService.Player source,List<PreparedCohortService.Player> players,
            PreparedCohortService.TicketedWorld world,PreparedCohortService.CommandAccess access,
            StockDataCommands storage,StockScoreboardCommands scoreboard,Dispatcher dispatcher)throws IOException {
        if(permission<2||permission>4||!command.startsWith("execute "))return Optional.empty();
        try {
            if(command.length()>4096)throw new IllegalArgumentException();
            var plan=parse(new Words(command),0,name->{
                if(world==null)throw new IllegalArgumentException();
                try{return world.blockLoot().orElseThrow(IllegalArgumentException::new).itemTagIds(name);}
                catch(StockBlockLoot.UnsupportedLoot unsupported){throw new IllegalArgumentException(unsupported);}
            },name->{
                if(world==null)throw new IllegalArgumentException();
                try{return world.blockLoot().orElseThrow(IllegalArgumentException::new).enchantmentTagIds(name);}
                catch(StockBlockLoot.UnsupportedLoot unsupported){throw new IllegalArgumentException(unsupported);}
            },name->{
                if(world==null)throw new IllegalArgumentException();
                try{return world.blockLoot().orElseThrow(IllegalArgumentException::new).selectedLensPredicate(name);}
                catch(StockBlockLoot.UnsupportedLoot unsupported){throw new IllegalArgumentException(unsupported);}
            });
            // The game-loop function source has no player entity or relative position.
            // Only position-independent stopwatch/storage and deterministic selected lens conditions may run here.
            if(residentSpatial(plan)||hasResidentOp(plan)||hasBlockData(plan)||source!=null&&world!=null&&hasStore(plan)){
                if(source==null||world==null)return Optional.empty();
                return typedExecute(plan,permission,feedback,source,players,world,access,storage,scoreboard);
            }
            boolean hasStore=hasStore(plan);
            // Preserve the existing dispatcher/authority for all ordinary
            // execute plans. A store plan is admitted only with an exact
            // typed stock data/count or fixed-score get terminal and positionless modifiers.
            if(hasStore&&(storage==null||!typedStoragePlan(plan,permission,scoreboard!=null)))return Optional.empty();
            if(source==null&&(!positionless(plan)||hasWorldTerminal(plan)))return Optional.empty();
            var context=source==null?new Context(null,null,null,null,false):
                    new Context(source,source.dimension(),source.motion().position(),source.motion().facing(),source.commandLocalAnchorLift()!=0);
            var packets=new ArrayList<byte[]>();var budget=new Budget();
            run(plan,List.of(context),players,world,access,storage,scoreboard,dispatcher,budget,feedback,false,packets,permission,List.of());
            return Optional.of(List.copyOf(packets));
        } catch(IllegalArgumentException invalid) {return Optional.empty();}
        catch(UnsupportedSelector|StockPlayerSelectors.UnsupportedOption unsupported) {return reply(true,true,"argument.entity.notfound.entity");}
        catch(Limit exceeded) {return reply(true,true,"commands.execute.failed");}
    }
    // One typed terminal and callback path for a real entity source.  A
    // resident never becomes a fabricated Player or reaches the dispatcher.
    private sealed interface TypedTerminal permits ResidentData,ResidentGet,ResidentAdd,FixedGet,StorageGet,StorageBlockSource,BlockGet,BlockMutation,BlockLoot,PlayerLoot,WorldWrite,NamedRandom,Condition {}
    private record ResidentData(String path,Double scale) implements TypedTerminal{}
    private record ResidentGet(String objective) implements TypedTerminal{}
    private record ResidentAdd(String holder,String objective,int amount) implements TypedTerminal{}
    private record FixedGet(String command) implements TypedTerminal{}
    private record StorageGet(String command) implements TypedTerminal{}
    private record StorageBlockSource(StockDataCommands.StorageBlockSource query) implements TypedTerminal{}
    private record BlockGet(StockDataCommands.BlockGet query) implements TypedTerminal{}
    private record BlockMutation(StockDataCommands.BlockMutation query) implements TypedTerminal{}
    private record BlockLoot(StockLootRecipeCommands.BlockLootPlan query) implements TypedTerminal{}
    private record PlayerLoot(StockLootRecipeCommands.PlayerLootPlan query) implements TypedTerminal{}
    private record WorldWrite(String command) implements TypedTerminal{}
    private record NamedRandom(StockRandomCommand.Sample sample) implements TypedTerminal{}
    private record Condition(Op op) implements TypedTerminal{}
    private record Outcome(boolean success,int result,List<byte[]> packets){}
    private interface Callback {void write(boolean success,int result)throws IOException;}
    private record TypedSource(PreparedCohortService.Player player,StockResidentActor resident,
                               String dimension,Vec3 position,AuthoritativeMovement.Angles facing,boolean eyes,
                               List<Callback> callbacks) {
        double lift(){return !eyes?0:resident!=null?resident.pick().eyeHeight():player.motion().profile().body().pose().eyeHeight(player.motion().profile().body().scale());}
        StockCommandPose pose(){return new StockCommandPose(dimension,position,facing,lift());}
        TypedSource pose(String d,Vec3 p,AuthoritativeMovement.Angles f,boolean e){return new TypedSource(player,resident,d,p,f,e,callbacks);}
        TypedSource actor(StockResidentActor r){return new TypedSource(null,r,dimension,position,facing,eyes,callbacks);}
        TypedSource actor(PreparedCohortService.Player p){return new TypedSource(p,null,dimension,position,facing,eyes,callbacks);}
        TypedSource callback(Callback c){var list=new ArrayList<>(callbacks);list.add(c);return new TypedSource(player,resident,dimension,position,facing,eyes,List.copyOf(list));}
        PreparedCohortService.Player playerSource(){
            return player==null?null:new Context(player,dimension,position,facing,eyes).source();
        }
    }
    private static boolean hasResidentOp(Plan plan){
        return plan.ops.stream().anyMatch(op->op.kind.equals("resident_store")||op.args.size()>0&&op.args.getFirst().equals("score"))
                ||plan.nested!=null&&hasResidentOp(plan.nested);
    }
    private static boolean hasBlockData(Plan plan){
        return plan.command!=null&&(plan.command.startsWith("data get block ")||plan.command.startsWith("data modify block ")||plan.command.startsWith("data remove block ")||StockDataCommands.looksLikeBlockStorageSource(plan.command))||
                plan.ops.stream().anyMatch(op->!op.args.isEmpty()&&op.args.getFirst().equals("data_block"))||
                plan.nested!=null&&hasBlockData(plan.nested);
    }
    private static TypedTerminal typedTerminal(Plan plan,int permission,PreparedCohortService.CommandAccess access,
                                                StockDataCommands storage,StockScoreboardCommands board)throws IOException{
        if(plan.nested!=null)return typedTerminal(plan.nested,permission,access,storage,board);
        if(plan.command==null){
            if(plan.ops.isEmpty())throw new IllegalArgumentException();
            return new Condition(plan.ops.getLast());
        }
        String command=plan.command;
        if(StockWorldCommands.positional(command)&&StockCommandInput.valid(command,permission))return new WorldWrite(command);
        if(storage!=null&&StockDataCommands.canGet(command,permission))return new StorageGet(command);
        if(storage!=null){
            var random=StockRandomCommand.parseNamedValue(command,permission);
            if(random.isPresent())return new NamedRandom(random.orElseThrow());
            var fromBlock=StockDataCommands.parseStorageBlockSource(command,permission);
            if(fromBlock.isPresent())return new StorageBlockSource(fromBlock.orElseThrow());
        }
        var block=StockDataCommands.parseBlockGet(command,permission);
        if(block.isPresent())return new BlockGet(block.orElseThrow());
        var loot=StockLootRecipeCommands.parseBlockLoot(command,permission);
        if(loot.isPresent())return new BlockLoot(loot.orElseThrow());
        var playerLoot=StockLootRecipeCommands.parsePlayerLoot(command,permission);
        if(playerLoot.isPresent()&&access!=null)return new PlayerLoot(playerLoot.orElseThrow());
        var mutation=StockDataCommands.parseBlockMutation(command,permission);
        if(mutation.isPresent())return new BlockMutation(mutation.orElseThrow());
        var input=new Words(command);
        String type=input.take();
        if(type.equals("data")&&input.take().equals("get")&&input.take().equals("entity")&&input.take().equals("@s")){
            String path=input.more()?input.take():null;Double scale=input.more()?Double.valueOf(input.take()):null;
            if(path!=null)StockStoragePath.countQuery(path);
            if(input.more()||scale!=null&&!Double.isFinite(scale))throw new IllegalArgumentException();
            return new ResidentData(path,scale);
        }
        if(type.equals("scoreboard")&&board!=null&&input.take().equals("players")){
            String action=input.take(),holder=input.take(),objective=input.take();
            if(!objective.matches("[A-Za-z0-9_.+-]+"))throw new IllegalArgumentException();
            if(action.equals("get")&&holder.equals("@s")&&!input.more())return new ResidentGet(objective);
            if(action.equals("add")&&(holder.equals("@s")||holder.matches("#[A-Za-z0-9_.+-]+"))){
                int amount=Integer.parseInt(input.take());
                if(amount<0||input.more()||access==null||!board.residentStaticObjective(objective))throw new IllegalArgumentException();
                return new ResidentAdd(holder,objective,amount);
            }
            if(StockScoreboardCommands.canGetFixed(command,permission))return new FixedGet(command);
        }
        throw new IllegalArgumentException("unowned typed terminal");
    }
    private static Optional<List<byte[]>> typedExecute(Plan plan,int permission,boolean feedback,
            PreparedCohortService.Player source,List<PreparedCohortService.Player> players,PreparedCohortService.TicketedWorld world,
            PreparedCohortService.CommandAccess access,StockDataCommands storage,StockScoreboardCommands board)throws IOException{
        var terminal=typedTerminal(plan,permission,access,storage,board);
        var steps=new ArrayList<Op>();Plan end=plan;
        for(;;){steps.addAll(end.ops);if(end.nested==null)break;end=end.nested;}
        if(terminal instanceof Condition)steps.removeLast();
        // Validate the complete typed family before evaluating any terminal.
        if(terminal instanceof StorageBlockSource&&steps.stream().anyMatch(op->op.kind.startsWith("resident_")))
            throw new IllegalArgumentException("unowned block-storage source actor");
        if(terminal instanceof NamedRandom&&(steps.stream().noneMatch(op->op.store!=null)||
                steps.stream().anyMatch(op->op.kind.startsWith("resident_"))))
            throw new IllegalArgumentException("unowned named random storage source");
        boolean resident=false;
        for(var op:steps){
            var a=op.args;
            if(op.kind.equals("resident_as")){if(board==null)throw new IllegalArgumentException();resident=true;}
            else if(op.kind.equals("as")&&!a.getFirst().equals("@s"))resident=false;
            if(op.kind.equals("resident_store")&&(!resident||board==null||access==null||!board.residentStaticObjective(a.get(1))))throw new IllegalArgumentException();
            if(op.store!=null&&storage==null)throw new IllegalArgumentException();
            if(op.kind.equals("if")||op.kind.equals("unless"))validateTypedCondition(op,resident,storage,board,access);
        }
        if(terminal instanceof Condition test)validateTypedCondition(test.op,resident,storage,board,access);
        if((terminal instanceof ResidentData||terminal instanceof ResidentGet||terminal instanceof ResidentAdd)&&!resident||terminal instanceof PlayerLoot&&resident)throw new IllegalArgumentException();
        var initial=new TypedSource(source,null,source.dimension(),source.motion().position(),source.motion().facing(),source.commandLocalAnchorLift()!=0,List.of());
        List<TypedSource> contexts=List.of(initial);boolean forked=false;
        var selector=new StockPlayerSelectors.Cut(players);
        for(var op:steps){
            var a=op.args;var next=new ArrayList<TypedSource>();
            if(op.kind.startsWith("resident_")&&!op.kind.equals("resident_store")||Set.of("as","at","if","unless").contains(op.kind)
                    ||(op.kind.equals("positioned")||op.kind.equals("rotated"))&&a.getFirst().equals("as"))forked=true;
            for(var c:contexts){
                if(op.store!=null){next.add(c.callback((success,result)->storage.store(op.store,success,result)));continue;}
                switch(op.kind){
                    case "resident_store" -> {var bound=c.resident;if(bound==null)throw new IllegalArgumentException();
                        next.add(c.callback((success,result)->board.residentStore(bound,a.get(1),success,result,a.getFirst().equals("success"),access)));}
                    case "resident_as","resident_at","resident_positioned","resident_rotated" -> {
                        var query=plainResidentCount(a.getFirst()).orElseThrow();
                        var picks=orderedResidentPicks(query,c.dimension,c.position,world,board).orElseThrow(IllegalArgumentException::new);
                        if(op.kind.equals("resident_as")){
                            var actors=world.residentCommandActors(picks,terminal instanceof ResidentData).orElseThrow(IllegalArgumentException::new);
                            if(actors.size()!=picks.size())throw new IllegalArgumentException();
                            var seen=new java.util.HashSet<java.util.UUID>();
                            for(int i=0;i<actors.size();i++){var actor=actors.get(i);
                                if(!actor.pick().equals(picks.get(i))||!seen.add(actor.pick().uuid()))throw new IllegalArgumentException();
                                board.residentActorDisplay(actor);next.add(c.actor(actor));}
                        }else for(var pick:picks)next.add(poseAt(c,pick,op.kind.substring("resident_".length())));
                    }
                    case "as","at","positioned","rotated" -> {
                        String kind=op.kind;
                        boolean redirected=kind.equals("as")||kind.equals("at")||a.getFirst().equals("as");
                        if(redirected){
                            String target=a.getLast();
                            if(c.resident!=null&&target.equals("@s"))next.add(kind.equals("as")?c:poseAt(c,c.resident.pick(),kind));
                            else{
                                // A player selection from a resident position
                                // has no supported player-identity adapter.
                                if(c.resident!=null)throw new IllegalArgumentException();
                                for(var player:selector.select(target,c.playerSource(),c.player)){
                                    if(kind.equals("as"))next.add(c.actor(player));
                                    else {
                                        var pos=player.motion().position();var facing=player.motion().facing();
                                        next.add(switch(kind){
                                            case "at" -> c.pose(player.dimension(),pos,facing,c.eyes);
                                            case "positioned" -> c.pose(c.dimension,pos,c.facing,c.eyes);
                                            default -> c.pose(c.dimension,c.position,facing,c.eyes);
                                        });
                                    }
                                }
                            }
                        }else if(kind.equals("positioned")&&a.getFirst().equals("over")){
                            int x=floor(c.position.x()),z=floor(c.position.z());
                            var level=world.level(c.dimension);if(level==null)continue;
                            var column=level.editable(new calcite.world.ChunkPos(x>>4,z>>4));if(column.isEmpty())continue;
                            var height=calcite.world.WorldChunk.Heightmap.valueOf(a.get(1).toUpperCase(Locale.ROOT));
                            var y=column.orElseThrow().world().height(height,x&15,z&15);
                            next.add(c.pose(c.dimension,new Vec3(c.position.x(),y,c.position.z()),c.facing,c.eyes));
                        }else if(kind.equals("positioned"))next.add(c.pose(c.dimension,position(a,c.position,c.facing,c.lift(),false),c.facing,false));
                        else{float yaw=(float)axis(a.get(0),c.facing.yaw()),pitch=(float)axis(a.get(1),c.facing.pitch());
                            if(!Float.isFinite(yaw)||!Float.isFinite(pitch))throw new IllegalArgumentException();
                            next.add(c.pose(c.dimension,c.position,new AuthoritativeMovement.Angles(yaw,pitch),c.eyes));}
                    }
                    case "in" -> {
                        String dimension=a.getFirst();if(world.level(dimension)==null)continue;
                        double scale=scale(c.dimension)/scale(dimension);var pos=c.position;
                        next.add(c.pose(dimension,new Vec3(pos.x()*scale,pos.y(),pos.z()*scale),c.facing,c.eyes));
                    }
                    case "anchored" -> next.add(c.pose(c.dimension,c.position,c.facing,a.getFirst().equals("eyes")));
                    case "align" -> {String axes=a.getFirst();var p=c.position;next.add(c.pose(c.dimension,new Vec3(axes.contains("x")?Math.floor(p.x()):p.x(),axes.contains("y")?Math.floor(p.y()):p.y(),axes.contains("z")?Math.floor(p.z()):p.z()),c.facing,c.eyes));}
                    case "if","unless" -> {var result=typedCondition(op,c,world,storage,board,access,selector,true);if(result.success)next.add(c);}
                    default -> throw new IllegalArgumentException("unowned typed modifier");
                }
                if(next.size()>MAX_BRANCHES)throw new Limit();
            }
            contexts=next;
        }
        var packets=new ArrayList<byte[]>();
        var sequences=terminal instanceof NamedRandom&&!contexts.isEmpty()?world.randomSequences().orElse(null):null;
        if(terminal instanceof NamedRandom&&!contexts.isEmpty()&&sequences==null)return Optional.empty();
        for(var c:contexts){
            Outcome out;
            if(terminal instanceof WorldWrite write){
                var result=StockWorldCommands.outcomeAt(write.command,permission,feedback,c.pose(),world,!c.callbacks.isEmpty());
                if(result.isEmpty())continue; // unsupported is not a native result
                var r=result.orElseThrow();out=new Outcome(r.success(),r.result(),r.packets());
            }else if(terminal instanceof Condition test)out=typedCondition(test.op,c,world,storage,board,access,selector,feedback);
            else if(terminal instanceof StorageGet get){
                var r=storage.getOutcome(get.command,permission,feedback).orElseThrow(IllegalArgumentException::new);
                out=new Outcome(r.success(),r.result(),r.packets());
            }else if(terminal instanceof NamedRandom random){
                if(c.player==null)continue;
                var r=StockRandomCommand.namedValue(random.sample,sequences,feedback);
                out=new Outcome(r.success(),r.result(),r.packets());
            }else if(terminal instanceof StorageBlockSource copy){
                if(c.player==null)continue;
                var result=storage.storageBlockSource(copy.query,c.pose(),world,feedback);
                if(result.isEmpty())continue;
                var r=result.orElseThrow();out=new Outcome(r.success(),r.result(),r.packets());
            }else if(terminal instanceof BlockGet get){
                var result=StockDataCommands.blockGet(get.query,c.pose(),world,feedback);
                if(result.isEmpty())continue;
                var r=result.orElseThrow();out=new Outcome(r.success(),r.result(),r.packets());
            }else if(terminal instanceof BlockMutation mutation){
                var result=StockDataCommands.blockMutation(mutation.query,c.pose(),world,feedback);
                if(result.isEmpty())continue;
                var r=result.orElseThrow();out=new Outcome(r.success(),r.result(),r.packets());
            }else if(terminal instanceof BlockLoot loot){
                var r=StockLootRecipeCommands.blockLoot(loot.query,c.pose(),world,feedback);
                out=new Outcome(r.success(),r.result(),r.packets());
            }else if(terminal instanceof PlayerLoot loot){
                var r=StockLootRecipeCommands.playerLoot(loot.query,c.playerSource(),players,world,access,feedback);
                out=new Outcome(r.success(),r.result(),r.packets());
            }else if(terminal instanceof ResidentData data){
                var r=StockDataCommands.residentGet(c.resident,board.residentActorDisplay(c.resident),data.path,data.scale,feedback);
                out=new Outcome(r.success(),r.result(),r.packets());
            }else{
                var r=switch(terminal){
                    case ResidentGet get -> board.residentGet(c.resident,board.residentActorDisplay(c.resident),get.objective,feedback);
                    case ResidentAdd add -> add.holder.equals("@s")?board.residentAdd(c.resident,board.residentActorDisplay(c.resident),add.objective,add.amount,feedback,access):
                            board.residentFakeAdd(add.holder,add.objective,add.amount,permission,feedback,source,players,access);
                    case FixedGet get -> board.getFixedOutcome(get.command,permission,feedback).orElseThrow(IllegalArgumentException::new);
                    default -> throw new IllegalStateException();
                };
                out=new Outcome(r.success(),r.result(),r.packets());
            }
            for(var callback:c.callbacks)callback.write(out.success,out.result);
            if(out.success||!forked)packets.addAll(out.packets);
        }
        return Optional.of(List.copyOf(packets));
    }
    private static TypedSource poseAt(TypedSource c,StockResidentPick p,String kind){
        var facing=new AuthoritativeMovement.Angles(p.yaw(),p.pitch());
        return switch(kind){
            case "at" -> c.pose(p.dimension(),p.position(),facing,c.eyes);
            case "positioned" -> c.pose(c.dimension,p.position(),c.facing,c.eyes);
            case "rotated" -> c.pose(c.dimension,c.position,facing,c.eyes);
            default -> throw new IllegalArgumentException();
        };
    }
    private static void validateTypedCondition(Op op,boolean resident,StockDataCommands storage,StockScoreboardCommands board,PreparedCohortService.CommandAccess access){
        var a=op.args;
        if(op.storage!=null){if(storage==null)throw new IllegalArgumentException();return;}
        if(op.stopwatch!=null||op.predicate!=null)return;
        if(op.itemQuery!=null){if(resident||access==null)throw new IllegalArgumentException();return;}
        if(a.isEmpty())throw new IllegalArgumentException();
        if(a.getFirst().equals("score")){if(!resident||board==null)throw new IllegalArgumentException();}
        else if(a.getFirst().equals("entity")){
            if(resident&&!a.get(1).equals("@s")&&plainResidentCount(a.get(1)).isEmpty())throw new IllegalArgumentException();
        }
        else if(!a.getFirst().equals("block")&&!a.getFirst().equals("data_block"))throw new IllegalArgumentException();
    }
    private static Outcome typedCondition(Op op,TypedSource c,PreparedCohortService.TicketedWorld world,
            StockDataCommands storage,StockScoreboardCommands board,PreparedCohortService.CommandAccess access,
            StockPlayerSelectors.Cut selector,boolean feedback)throws IOException{
        var a=op.args;boolean expected=op.kind.equals("if"),pass;int count=-1;
        if(op.storage!=null){count=storage.countMatching(op.storage);pass=count>0;}
        else if(!a.isEmpty()&&a.getFirst().equals("data_block")){
            var r=StockDataCommands.blockCount(String.join(" ",a.subList(1,4)),a.get(4),c.pose(),world,expected,feedback)
                    .orElseThrow(IllegalArgumentException::new);
            return new Outcome(r.success(),r.result(),r.packets());
        }else if(op.stopwatch!=null){
            var elapsed=world.stopwatches().orElseThrow(IllegalArgumentException::new).elapsedMillis(op.stopwatch.id);
            if(elapsed.isEmpty())return new Outcome(false,0,reply(true,true,"commands.stopwatch.does_not_exist",text(op.stopwatch.id)).orElseThrow());
            pass=op.stopwatch.range.matches(StockStopwatchCommand.seconds(elapsed.getAsLong()));
        }else if(op.predicate!=null){
            if(!a.isEmpty()&&a.getFirst().equals("lens_entity")){
                count=StockStorageLensItemQuery.parse(a.get(1)).orElseThrow().count(world,op.predicate);
                pass=count>0;
            }else try{pass=op.predicate.matches();}catch(StockBlockLoot.UnsupportedLoot refused){throw new IllegalArgumentException(refused);}
        }else if(a.getFirst().equals("score")){
            var r=board.residentMatches(c.resident,a.get(2),StockResidentScoreFilter.Range.parse(a.get(3)),expected,feedback);
            return new Outcome(r.success(),r.result(),r.packets());
        }else if(op.itemQuery!=null){
            if(c.player==null)throw new IllegalArgumentException();
            var targets=selector.select(a.get(1),c.playerSource(),c.player);if(targets.isEmpty())throw new UnsupportedSelector();
            count=0;
            for(var target:targets){
                var cut=access.commandItems(target.id(),op.itemQuery.slots);
                if(cut.isEmpty()||cut.orElseThrow().size()!=op.itemQuery.slots.length)throw new UnsupportedSelector();
                for(var stack:cut.orElseThrow())if(op.itemQuery.predicate.test(stack))count+=stack.count();
            }
            pass=count>0;
        }else if(a.getFirst().equals("entity")){
            String target=a.get(1);
            if(target.equals("@s"))count=1;
            else{
                var resident=plainResidentCount(target);
                if(resident.isPresent()){
                    var query=resident.orElseThrow();var area=query.spatial.isEmpty()?null:StockResidentSelectorArea.resolve(query.spatial,c.position);
                    var filter=query.scoreFilter;if(filter.active()&&board==null)throw new IllegalArgumentException();
                    var n=filter.active()?world.selectorScoredResident(
                        query.family.startsWith("#")?query.family:"minecraft:"+query.family,c.dimension,query.tags,area,board.residentSelectorFilter(filter)):
                        query.family.startsWith("#")?world.selectorProjectileTag(query.family.substring(1),c.dimension,query.tags,area):
                        query.spatial.isEmpty()?world.selectorStockCount("minecraft:"+query.family,query.tags):world.selectorResidentArea(c.dimension,"minecraft:"+query.family,query.tags,area);
                    if(n.isEmpty())throw new IllegalArgumentException("incomplete stock selector");
                    count=(int)Math.min((long)query.limit,n.getAsLong());
                }else{
                    if(c.player==null)throw new IllegalArgumentException();
                    var condition=playerCondition(target);
                    if(condition.filter.active()&&board==null)throw new IllegalArgumentException();
                    count=condition.filter.active()?selector.selectWhere(condition.base,c.playerSource(),c.player,board.playerSelectorFilter(condition.filter)).size():
                        selector.select(condition.base,c.playerSource(),c.player).size();
                }
            }
            pass=count>0;
        }
        else {
            var matched=StockWorldCommands.testBlock(c.pose(),String.join(" ",a.subList(1,4)),a.get(4),world);
            if(matched.isEmpty())return new Outcome(false,0,reply(true,true,"argument.pos.unloaded").orElseThrow());
            pass=matched.orElseThrow();
        }
        boolean success=pass==expected;
        var result=count<0?reply(feedback,!success,success?"commands.execute.conditional.pass":"commands.execute.conditional.fail"):
                expected?(success?reply(feedback,false,"commands.execute.conditional.pass_count",number(count)):reply(true,true,"commands.execute.conditional.fail")):
                         (success?reply(feedback,false,"commands.execute.conditional.pass"):reply(true,true,"commands.execute.conditional.fail_count",number(count)));
        return new Outcome(success,success?(expected&&count>=0?count:1):0,result.orElseThrow());
    }
    private static Optional<List<StockResidentPick>> orderedResidentPicks(PlainResidentCount query,String dimension,Vec3 origin,
            PreparedCohortService.TicketedWorld world,StockScoreboardCommands scoreboard)throws IOException{
        return orderedResidentPicks(query,dimension,origin,world,scoreboard,false);
    }
    private static Optional<List<StockResidentPick>> orderedResidentPicks(PlainResidentCount query,String dimension,Vec3 origin,
            PreparedCohortService.TicketedWorld world,StockScoreboardCommands scoreboard,boolean loose)throws IOException{
        if(world==null||(!loose&&LiveResidentMobs.type("minecraft:"+query.family)==null))return Optional.empty();
        var area=query.spatial.isEmpty()?null:StockResidentSelectorArea.resolve(query.spatial,origin);
        if(query.scoreFilter.active()&&scoreboard==null)return Optional.empty();
        var filter=query.scoreFilter.active()?scoreboard.residentSelectorFilter(query.scoreFilter):null;
        var picked=world.selectorLivingPicks(dimension,"minecraft:"+query.family,query.tags,area,filter);
        if(picked.isEmpty())return Optional.empty();
        var rows=new ArrayList<>(picked.orElseThrow());Vec3 distanceOrigin=area!=null?area.origin():origin;
        if(!query.ordering.equals("arbitrary")){
            var comparator=java.util.Comparator.comparingDouble((StockResidentPick p)->{
                var v=p.position();double dx=v.x()-distanceOrigin.x(),dy=v.y()-distanceOrigin.y(),dz=v.z()-distanceOrigin.z();
                return dx*dx+dy*dy+dz*dz;
            });
            rows.sort(query.ordering.equals("furthest")?comparator.reversed():comparator);
        }
        int n=Math.min(query.limit,rows.size());if(n>MAX_BRANCHES)throw new Limit();
        return Optional.of(List.copyOf(rows.subList(0,n)));
    }
    static boolean looseItemSelector(String token){
        return plainResidentCount(token).map(q->q.family.equals("item")).orElse(false);
    }
    static Optional<List<StockResidentPick>> looseItemPicks(String token,PreparedCohortService.Player source,
            PreparedCohortService.TicketedWorld world,StockScoreboardCommands board)throws IOException{
        var query=plainResidentCount(token);
        return query.isPresent()&&query.orElseThrow().family.equals("item")?
                orderedResidentPicks(query.orElseThrow(),source.dimension(),source.motion().position(),world,board,true):Optional.empty();
    }
    private static boolean residentSpatial(Plan plan){
        return plan.ops.stream().anyMatch(op->op.kind.startsWith("resident_"))||plan.nested!=null&&residentSpatial(plan.nested);
    }
    private static boolean positionless(Plan plan){
        return !plan.ops.isEmpty()&&plan.ops.stream().allMatch(op->op.stopwatch!=null||op.storage!=null||op.store!=null||op.predicate!=null)
                &&(plan.nested==null||positionless(plan.nested));
    }
    private static boolean hasWorldTerminal(Plan plan){
        return plan.command!=null&&StockWorldCommands.positional(plan.command)||plan.nested!=null&&hasWorldTerminal(plan.nested);
    }
    private static boolean hasStore(Plan plan){
        return plan.ops.stream().anyMatch(op->op.store!=null)||(plan.nested!=null&&hasStore(plan.nested));
    }
    private static boolean typedStoragePlan(Plan plan,int permission,boolean scoreOwner)throws IOException{
        if(plan.ops.stream().anyMatch(op->op.storage==null&&op.store==null))return false;
        if(plan.nested!=null)return typedStoragePlan(plan.nested,permission,scoreOwner);
        if(plan.command!=null)return StockDataCommands.canGet(plan.command,permission)
                ||scoreOwner&&StockScoreboardCommands.canGetFixed(plan.command,permission)
                ||StockWorldCommands.positional(plan.command)&&StockCommandInput.valid(plan.command,permission);
        return !plan.ops.isEmpty()&&plan.ops.getLast().storage!=null;
    }
    private static final class UnsupportedSelector extends RuntimeException {}
    private static final class Limit extends RuntimeException {}

    private static Plan parse(Words input,int depth,Function<String,Set<Integer>> itemTags,
            Function<String,Set<Integer>> enchantmentTags,
            Function<String,StockBlockLoot.SelectedLensPredicate> predicates) {
        if(depth>MAX_NESTING)throw new IllegalArgumentException();
        if(!input.take().equals("execute"))throw new IllegalArgumentException();
        var ops=new ArrayList<Op>();
        while(input.more()) {
            if(ops.size()>=MAX_MODIFIERS)throw new IllegalArgumentException();
            String kind=input.take();
            if(kind.equals("run")) {
                if(!input.more())throw new IllegalArgumentException();
                if(input.text.startsWith("execute ",input.at))
                    return new Plan(List.copyOf(ops),null,parse(input,depth+1,itemTags,enchantmentTags,predicates));
                return new Plan(List.copyOf(ops),input.rest(),null);
            }
            var args=new ArrayList<String>();
            switch(kind) {
                case "as" -> {
                    String target=input.take();var query=plainResidentCount(target);
                    if(query.isPresent()&&LiveResidentMobs.type("minecraft:"+query.orElseThrow().family)!=null){
                        StockPlayerSelectors.validate(target);args.add(target);kind="resident_as";
                    }else playerSelector(target,args);
                }
                case "at" -> {
                    String target=input.take();var query=plainResidentCount(target);
                    if(query.isPresent()&&LiveResidentMobs.type("minecraft:"+query.orElseThrow().family)!=null){
                        StockPlayerSelectors.validate(target);args.add(target);kind="resident_at";
                    }else playerSelector(target,args);
                }
                case "positioned","rotated" -> {
                    String first=input.take();
                    args.add(first);
                    if(first.equals("as")){
                        String target=input.take();var query=plainResidentCount(target);
                        if(query.isPresent()&&LiveResidentMobs.type("minecraft:"+query.orElseThrow().family)!=null){
                            StockPlayerSelectors.validate(target);args.clear();args.add(target);kind="resident_"+kind;
                        }else playerSelector(target,args);
                    }
                    else if(kind.equals("positioned")&&first.equals("over")){
                        String height=input.take();
                        if(!Set.of("world_surface","ocean_floor","motion_blocking","motion_blocking_no_leaves").contains(height))
                            throw new IllegalArgumentException("heightmap");
                        args.add(height);
                    }else {
                        int count=kind.equals("positioned")?3:2;
                        for(int i=1;i<count;i++)args.add(input.take());
                        coordinates(args,kind.equals("positioned"));
                    }
                }
                case "in" -> {
                    String dim=qualified(input.take());
                    if(!DIMENSIONS.contains(dim))throw new IllegalArgumentException();
                    args.add(dim);
                }
                case "anchored" -> {
                    String anchor=input.take();
                    if(!Set.of("eyes","feet").contains(anchor))throw new IllegalArgumentException();
                    args.add(anchor);
                }
                case "store" -> {
                    String mode=input.take();
                    String target=input.take();
                    if(target.equals("score")){
                        if(!Set.of("result","success").contains(mode)||!input.take().equals("@s"))throw new IllegalArgumentException();
                        String objective=input.take();if(!objective.matches("[A-Za-z0-9_.+-]+"))throw new IllegalArgumentException();
                        ops.add(new Op("resident_store",List.of(mode,objective)));if(!input.more())throw new IllegalArgumentException();continue;
                    }
                    if(!target.equals("storage"))throw new IllegalArgumentException();
                    var query=StockDataCommands.storeQuery(mode,input.take(),input.take(),input.take(),input.take());
                    ops.add(new Op(kind,List.of(),query));
                    if(!input.more())throw new IllegalArgumentException("store needs a terminal command");
                    continue;
                }
                case "align" -> {
                    String axes=input.take();
                    if(!axes.matches("[xyz]{1,3}")||axes.chars().distinct().count()!=axes.length())
                        throw new IllegalArgumentException();
                    args.add(axes);
                }
                case "if","unless" -> {
                    String type=input.take();args.add(type);
                    if(type.equals("entity")){
                        String target=input.take();
                        var selectedLens=StockStorageLensItemQuery.parse(target);
                        if(selectedLens.isPresent()){
                            StockPlayerSelectors.validate(target);args.clear();args.add("lens_entity");args.add(target);
                            ops.add(new Op(kind,List.copyOf(args),predicates.apply(selectedLens.orElseThrow().predicate())));
                            if(!input.more())return new Plan(List.copyOf(ops),null,null);
                            continue;
                        }
                        if(plainResidentCount(target).isPresent()){
                            StockPlayerSelectors.validate(target);args.add(target);
                        }else{
                            var condition=playerCondition(target);
                            StockPlayerSelectors.validate(target);
                            playerSelector(condition.base,new ArrayList<>());
                            args.add(target);
                        }
                        if(!input.more()){
                            ops.add(new Op(kind,List.copyOf(args)));
                            return new Plan(List.copyOf(ops),null,null);
                        }
                    }
                    else if(type.equals("score")){
                        if(!input.take().equals("@s"))throw new IllegalArgumentException();
                        args.add("@s");String objective=input.take();if(!input.take().equals("matches"))throw new IllegalArgumentException();
                        String range=input.take();StockResidentScoreFilter.Range.parse(range);args.add(objective);args.add(range);
                        if(!input.more()){ops.add(new Op(kind,List.copyOf(args)));return new Plan(List.copyOf(ops),null,null);}
                    }
                    else if(type.equals("block")) {
                        for(int i=0;i<3;i++)args.add(input.take());
                        coordinates(args.subList(1,4),true);
                        String block=qualified(input.take());
                        if(BLOCKS.blockTypeId(block)<0)throw new IllegalArgumentException();
                        args.add(block);
                        if(!input.more()){ops.add(new Op(kind,List.copyOf(args)));return new Plan(List.copyOf(ops),null,null);}
                    } else if(type.equals("items")){
                        if(!input.take().equals("entity"))throw new IllegalArgumentException();
                        selector(input,args);
                        int[] slots=querySlots(input.take());
                        var predicate=StockItemTest.compile(input.take(),itemTags,enchantmentTags);
                        ops.add(new Op(kind,List.copyOf(args),new ItemQuery(slots,predicate)));
                        if(!input.more())return new Plan(List.copyOf(ops),null,null);
                        continue;
                    } else if(type.equals("data")){
                        String target=input.take();
                        if(target.equals("block")){
                            args.clear();args.add("data_block");
                            for(int i=0;i<3;i++)args.add(input.take());
                            coordinates(args.subList(1,4),true);String path=input.take();StockStoragePath.countQuery(path);args.add(path);
                            ops.add(new Op(kind,List.copyOf(args)));
                            if(!input.more())return new Plan(List.copyOf(ops),null,null);
                            continue;
                        }
                        if(!target.equals("storage"))throw new IllegalArgumentException();
                        var query=StockDataCommands.storageQuery(input.take(),input.take());
                        ops.add(new Op(kind,List.copyOf(args),query));
                        if(!input.more())return new Plan(List.copyOf(ops),null,null);
                        continue;
                    } else if(type.equals("predicate")){
                        // Resolve the selected named lens before any dispatch.
                        // Inline/random/entity predicates and arbitrary callbacks
                        // remain outside this grammar.
                        var predicate=predicates.apply(input.take());
                        ops.add(new Op(kind,List.copyOf(args),predicate));
                        if(!input.more())return new Plan(List.copyOf(ops),null,null);
                        continue;
                    } else if(type.equals("stopwatch")){
                        String id=calcite.world.SavedWorldStart.StockStopwatchSave.canonicalId(input.take());
                        var range=StockStopwatchCommand.range(input.take());
                        ops.add(new Op(kind,List.copyOf(args),new StopwatchQuery(id,range)));
                        if(!input.more())return new Plan(List.copyOf(ops),null,null);
                        continue;
                    } else throw new IllegalArgumentException();
                }
                default -> throw new IllegalArgumentException();
            }
            ops.add(new Op(kind,List.copyOf(args)));
        }
        throw new IllegalArgumentException();
    }
    private static void selector(Words input,List<String> args) {
        playerSelector(input.take(),args);
    }
    // The native item fast count and owned stock living type/tag
    // cases are narrowly read-only. Not an executor/position/slot target,
    // and not a generic entity selector. No distance, NBT or predicates.
    private static final Set<String> RESIDENT_SPATIAL=Set.of("x","y","z","dx","dy","dz","distance");
    private record PlainResidentCount(String family,int limit,String ordering,List<String> tags,Map<String,String> spatial,StockResidentScoreFilter scoreFilter){}
    private static Optional<PlainResidentCount> plainResidentCount(String token){
        if(!token.startsWith("@e[")||!token.endsWith("]"))return Optional.empty();
        String family=null;
        boolean limited=false,sorted=false;String ordering="arbitrary";
        int limit=Integer.MAX_VALUE;
        var tags=new ArrayList<String>();
        var spatial=new LinkedHashMap<String,String>();
        String team=null;boolean inverted=false,scored=false;Map<String,StockResidentScoreFilter.Range> scores=Map.of();
        var parts=new ArrayList<String>();int depth=0,start=3;
        for(int i=3;i<token.length()-1;i++){
            char c=token.charAt(i);if(c=='{')depth++;else if(c=='}')depth--;else if(c==','&&depth==0){parts.add(token.substring(start,i));start=i+1;}
            if(depth<0||depth>1)return Optional.empty();
        }
        if(depth!=0)return Optional.empty();parts.add(token.substring(start,token.length()-1));
        for(var part:parts){
            var field=part.split("=",2);
            if(field.length!=2)return Optional.empty();
            String key=field[0].trim(),value=field[1].trim();
            if(key.equals("type")&&family==null){
                if(value.startsWith("#")){
                    String id=value.substring(1);if(id.startsWith(":"))id="minecraft"+id;else if(id.indexOf(':')<0)id="minecraft:"+id;
                    if(!StockProjectileTypeTags.supported(id))return Optional.empty();
                    family="#"+id;continue;
                }
                if(value.startsWith(":"))value="minecraft"+value;
                if(value.startsWith("minecraft:"))value=value.substring("minecraft:".length());
                if(!LiveItemEntities.stockSelectorFamily("minecraft:"+value))return Optional.empty();
                family=value;
            }else if(key.equals("limit")&&!limited&&value.matches("[0-9]+")){
                try{limit=Integer.parseInt(value);}catch(NumberFormatException invalid){return Optional.empty();}
                if(limit<=0)return Optional.empty();
                limited=true;
            }else if(key.equals("sort")&&!sorted&&Set.of("arbitrary","nearest","furthest").contains(value)){
                // This route returns a count, never entity IDs. These three
                // orderings cannot change count/limit; random is still unowned.
                sorted=true;ordering=value;
            }else if(key.equals("tag")&&value.matches("!?[a-zA-Z0-9_.+-]*"))tags.add(value);
            else if(key.equals("team")&&team==null){
                inverted=value.startsWith("!");team=inverted?value.substring(1):value;
                if(!team.matches("[a-zA-Z0-9_.+-]*"))return Optional.empty();
            }else if(key.equals("scores")&&!scored){scores=StockResidentScoreFilter.parseScores(value);scored=true;}
            else if(RESIDENT_SPATIAL.contains(key)&&spatial.putIfAbsent(key,value)==null){}
            else return Optional.empty();
        }
        if(family==null)return Optional.empty();
        if(!spatial.isEmpty())StockResidentSelectorArea.resolve(spatial,new Vec3(0,0,0));
        return Optional.of(new PlainResidentCount(family,limit,ordering,List.copyOf(tags),Map.copyOf(spatial),new StockResidentScoreFilter(team,inverted,scores)));
    }
    private static final StockResidentScoreFilter NO_SCORE_FILTER=new StockResidentScoreFilter(null,false,Map.of());
    private record PlayerCondition(String base,StockResidentScoreFilter filter){}
    private static PlayerCondition playerCondition(String token){
        if(!token.startsWith("@")||token.length()<4||token.charAt(2)!='['||!token.endsWith("]"))
            return new PlayerCondition(token,NO_SCORE_FILTER);
        // Preserve quoted ordinary options. Remove only the two read-only
        // scoreboard predicates, after the complete native grammar validates.
        var parts=new ArrayList<String>();int depth=0,start=3;char quote=0;boolean escaped=false;
        for(int i=3;i<token.length()-1;i++){
            char c=token.charAt(i);
            if(quote!=0){if(escaped)escaped=false;else if(c=='\\')escaped=true;else if(c==quote)quote=0;}
            else if(c=='\''||c=='"')quote=c;
            else if(c=='{')depth++;
            else if(c=='}')depth--;
            else if(c==','&&depth==0){parts.add(token.substring(start,i));start=i+1;}
        }
        parts.add(token.substring(start,token.length()-1));
        var base=new ArrayList<String>();String team=null;boolean inverted=false,scored=false;
        Map<String,StockResidentScoreFilter.Range> scores=Map.of();
        for(var part:parts){
            var pair=part.split("=",2);
            if(pair.length!=2){base.add(part);continue;}
            String key=pair[0].trim(),value=pair[1].trim();
            if(key.equals("team")&&team==null){
                inverted=value.startsWith("!");team=inverted?value.substring(1):value;
                if(!team.matches("[a-zA-Z0-9_.+-]*"))throw new IllegalArgumentException("team");
            }else if(key.equals("scores")&&!scored){scores=StockResidentScoreFilter.parseScores(value);scored=true;}
            else if(key.equals("team")||key.equals("scores"))throw new IllegalArgumentException("duplicate scoreboard predicate");
            else base.add(part);
        }
        if(team==null&&!scored)return new PlayerCondition(token,NO_SCORE_FILTER);
        // Random selector order consumes an unported native RNG stream.
        if(token.charAt(1)=='r'||base.stream().anyMatch(part->part.trim().matches("sort\\s*=\\s*random")))
            throw new IllegalArgumentException("random scoreboard selector");
        String stripped=base.isEmpty()?token.substring(0,2):token.substring(0,3)+String.join(",",base)+"]";
        return new PlayerCondition(stripped,new StockResidentScoreFilter(team,inverted,scores));
    }
    private static void playerSelector(String token,List<String> args){
        StockPlayerSelectors.validate(token);
        // Live entity selection currently supports players. Refuse entity selectors that can include mobs.
        if((token.startsWith("@e")||token.startsWith("@n"))&&!token.matches(".*(?:\\[|,)\\s*type\\s*=\\s*(?:minecraft:)?player\\s*(?:,|\\]).*"))
            throw new IllegalArgumentException();
        args.add(token);
    }
    private static int[] querySlots(String name){
        return switch(name){
            case "contents"->new int[]{0};
            case "hotbar.*"->java.util.stream.IntStream.range(0,9).toArray();
            case "inventory.*"->java.util.stream.IntStream.range(9,36).toArray();
            case "container.*"->java.util.stream.IntStream.range(0,36).toArray();
            case "weapon","weapon.mainhand"->new int[]{98};
            case "weapon.offhand"->new int[]{99};
            case "weapon.*"->new int[]{98,99};
            case "armor.feet"->new int[]{100};
            case "armor.legs"->new int[]{101};
            case "armor.chest"->new int[]{102};
            case "armor.head"->new int[]{103};
            default -> {
                int dot=name.indexOf('.');
                if(dot<0)throw new IllegalArgumentException();
                String suffix=name.substring(dot+1);
                if(!suffix.matches("0|[1-9][0-9]*"))throw new IllegalArgumentException();
                int index=Integer.parseInt(suffix);
                int slot=switch(name.substring(0,dot)){
                    case "container" -> index<36?index:-1;
                    case "hotbar" -> index<9?index:-1;
                    case "inventory" -> index<27?index+9:-1;
                    default -> -1;
                };
                if(slot<0)throw new IllegalArgumentException();
                yield new int[]{slot};
            }
        };
    }
    private static String qualified(String name){return name.indexOf(':')<0?"minecraft:"+name:name;}
    private static void coordinates(List<String> values,boolean position) {
        boolean local=values.getFirst().startsWith("^");
        if(local&&!position)throw new IllegalArgumentException();
        for(String value:values) {
            if(value.startsWith("^")!=local)throw new IllegalArgumentException();
            String number=value.startsWith("^")||value.startsWith("~")?value.substring(1):value;
            if(number.isEmpty()&&(value.equals("^")||value.equals("~")))continue;
            if(!number.matches("-?(?:[0-9]+(?:\\.[0-9]*)?|\\.[0-9]+)"))throw new IllegalArgumentException();
            if(!Double.isFinite(Double.parseDouble(number)))throw new IllegalArgumentException();
        }
    }
    private static void run(Plan plan,List<Context> initial,List<PreparedCohortService.Player> players,
            PreparedCohortService.TicketedWorld world,PreparedCohortService.CommandAccess access,StockDataCommands storage,StockScoreboardCommands scoreboard,Dispatcher dispatcher,Budget budget,
            boolean feedback,boolean forked,ArrayList<byte[]> packets,int permission,List<StockDataCommands.StoreQuery> inherited)throws IOException {
        List<Context> contexts=initial;
        List<StockDataCommands.StoreQuery> stores=inherited;
        ArrayList<StockDataCommands.StoreQuery> ownedStores=null;
        for(int step=0;step<plan.ops.size();step++) {
            var op=plan.ops.get(step);
            boolean terminal=plan.command==null&&plan.nested==null&&step==plan.ops.size()-1;
            if(!terminal&&(op.kind.equals("if")||op.kind.equals("unless")||op.kind.equals("as")||op.kind.equals("at")||op.kind.startsWith("resident_")
                    ||(op.kind.equals("positioned")||op.kind.equals("rotated"))&&op.args.getFirst().equals("as")))forked=true;
            if(op.store!=null){
                if(storage==null)throw new IllegalArgumentException("stock command storage unavailable");
                // All store plans are preflighted to one positionless source;
                // chain callback order stays the native modifier order.
                if(!contexts.isEmpty()){
                    if(ownedStores==null){ownedStores=new ArrayList<>(stores);stores=ownedStores;}
                    ownedStores.add(op.store);
                }
                continue;
            }
            var next=new ArrayList<Context>();
            for(var c:contexts) {
                var a=op.args;
                switch(op.kind) {
                    case "as","at" -> {
                        for(var p:select(a.getFirst(),c,players,budget))
                            next.add(op.kind.equals("as")?c.actor(p):c.at(p));
                    }
                    case "positioned","rotated" -> {
                        if(a.getFirst().equals("as")) {
                            for(var p:select(a.get(1),c,players,budget))
                                next.add(op.kind.equals("positioned")
                                        ?new Context(c.actor,c.dimension,p.motion().position(),c.facing,c.eyes)
                                        :new Context(c.actor,c.dimension,c.pos,p.motion().facing(),c.eyes));
                        } else if(op.kind.equals("positioned")&&a.getFirst().equals("over")){
                            // Native Over preserves the source's X/Z, anchor
                            // and facing, and reads the heightmap at floor(X/Z).
                            // Only the existing FULL holder is admitted; there
                            // is no command-triggered ticket or generation.
                            int x=floor(c.pos.x()),z=floor(c.pos.z());
                            var kind=switch(a.get(1)){
                                case "world_surface" -> calcite.world.WorldChunk.Heightmap.WORLD_SURFACE;
                                case "ocean_floor" -> calcite.world.WorldChunk.Heightmap.OCEAN_FLOOR;
                                case "motion_blocking" -> calcite.world.WorldChunk.Heightmap.MOTION_BLOCKING;
                                case "motion_blocking_no_leaves" -> calcite.world.WorldChunk.Heightmap.MOTION_BLOCKING_NO_LEAVES;
                                default -> throw new IllegalArgumentException("heightmap");
                            };
                            var level=world.level(c.dimension);
                            var column=level==null?Optional.<calcite.world.SavedChunkFeed.LoadedChunk>empty():
                                    level.editable(new calcite.world.ChunkPos(x>>4,z>>4));
                            if(column.isEmpty()){
                                if(!forked)packets.addAll(reply(true,true,"argument.pos.unloaded").orElseThrow());
                                continue;
                            }
                            int y=column.orElseThrow().world().height(kind,x&15,z&15);
                            next.add(new Context(c.actor,c.dimension,new Vec3(c.pos.x(),y,c.pos.z()),c.facing,c.eyes));
                        } else if(op.kind.equals("positioned"))
                            next.add(new Context(c.actor,c.dimension,position(a,c,false),c.facing,false));
                        else {
                            float yaw=(float)axis(a.get(0),c.facing.yaw());
                            float pitch=(float)axis(a.get(1),c.facing.pitch());
                            if(!Float.isFinite(yaw)||!Float.isFinite(pitch))throw new IllegalArgumentException();
                            next.add(new Context(c.actor,c.dimension,c.pos,new AuthoritativeMovement.Angles(yaw,pitch),c.eyes));
                        }
                    }
                    case "in" -> {
                        String dimension=a.getFirst();
                        // A missing dimension has no usable execution context.
                        try{world.level(dimension);}catch(IOException|IllegalArgumentException|IllegalStateException unavailable){continue;}
                        double scale=scale(c.dimension)/scale(dimension);
                        next.add(new Context(c.actor,dimension,new Vec3(c.pos.x()*scale,c.pos.y(),c.pos.z()*scale),c.facing,c.eyes));
                    }
                    case "anchored" -> next.add(new Context(c.actor,c.dimension,c.pos,c.facing,a.getFirst().equals("eyes")));
                    case "align" -> {
                        String axes=a.getFirst();var p=c.pos;
                        next.add(new Context(c.actor,c.dimension,new Vec3(axes.contains("x")?Math.floor(p.x()):p.x(),
                                axes.contains("y")?Math.floor(p.y()):p.y(),axes.contains("z")?Math.floor(p.z()):p.z()),c.facing,c.eyes));
                    }
                    case "if","unless" -> {
                        boolean pass;
                        if(op.storage!=null){
                            if(storage==null)throw new IllegalArgumentException("stock command storage unavailable");
                            int count=storage.countMatching(op.storage);
                            pass=count>0;
                            if(terminal){
                                if(++budget.branches>MAX_BRANCHES)throw new Limit();
                                boolean positive=op.kind.equals("if");
                                boolean success=pass==positive;
                                if(!stores.isEmpty())storeAll(storage,stores,success,success?(positive?count:1):0);
                                // Native execute_run hides CommandSyntaxException
                                // feedback for failed fork branches, not successful ones.
                                if(pass==positive||!forked){
                                    var result=positive?(pass?reply(feedback,false,"commands.execute.conditional.pass_count",number(count)):
                                            reply(true,true,"commands.execute.conditional.fail")):
                                            (pass?reply(true,true,"commands.execute.conditional.fail_count",number(count)):
                                                    reply(feedback,false,"commands.execute.conditional.pass"));
                                    packets.addAll(result.orElseThrow());
                                }
                                continue;
                            }
                        }else if(op.predicate!=null){
                            // A refused lens read is not false, especially for
                            // "unless". Preserve the existing unsupported route.
                            int selectedCount=-1;
                            if(!a.isEmpty()&&a.getFirst().equals("lens_entity")){
                                selectedCount=StockStorageLensItemQuery.parse(a.get(1)).orElseThrow().count(world,op.predicate);
                                pass=selectedCount>0;
                            }else try{pass=op.predicate.matches();}
                            catch(StockBlockLoot.UnsupportedLoot refused){throw new IllegalArgumentException(refused);}
                            if(terminal){
                                if(++budget.branches>MAX_BRANCHES)throw new Limit();
                                boolean positive=op.kind.equals("if");
                                if(pass==positive||!forked){
                                    var result=selectedCount<0?reply(pass==positive?feedback:true,pass!=positive,
                                            pass==positive?"commands.execute.conditional.pass":"commands.execute.conditional.fail"):
                                            positive?(pass?reply(feedback,false,"commands.execute.conditional.pass_count",number(selectedCount)):
                                                    reply(true,true,"commands.execute.conditional.fail")):
                                                    (pass?reply(true,true,"commands.execute.conditional.fail_count",number(selectedCount)):reply(feedback,false,"commands.execute.conditional.pass"));
                                    packets.addAll(result.orElseThrow());
                                }
                                continue;
                            }
                        }else if(op.stopwatch!=null){
                            if(world==null||world.stopwatches().isEmpty())throw new IllegalArgumentException();
                            var elapsed=world.stopwatches().orElseThrow().elapsedMillis(op.stopwatch.id);
                            if(elapsed.isEmpty()){
                                // Native conditions fork. A redirected missing watch is a quiet
                                // failed modifier, never a false value that can pass "unless".
                                if(terminal){
                                    if(++budget.branches>MAX_BRANCHES)throw new Limit();
                                    if(!forked)packets.addAll(reply(true,true,"commands.stopwatch.does_not_exist",text(op.stopwatch.id)).orElseThrow());
                                }
                                continue;
                            }
                            pass=op.stopwatch.range.matches(StockStopwatchCommand.seconds(elapsed.getAsLong()));
                            if(terminal){
                                if(++budget.branches>MAX_BRANCHES)throw new Limit();
                                boolean expected=op.kind.equals("if");
                                if(pass==expected)packets.addAll(reply(feedback,false,"commands.execute.conditional.pass").orElseThrow());
                                else if(!forked)packets.addAll(reply(true,true,"commands.execute.conditional.fail").orElseThrow());
                                continue;
                            }
                        }else if(op.itemQuery!=null){
                            if(access==null)throw new IllegalArgumentException();
                            var targets=select(a.get(1),c,players,budget);
                            if(targets.isEmpty())throw new UnsupportedSelector();
                            int count=0;
                            for(var target:targets){
                                var cut=access.commandItems(target.id(),op.itemQuery.slots);
                                if(cut.isEmpty()||cut.orElseThrow().size()!=op.itemQuery.slots.length)throw new UnsupportedSelector();
                                for(var stack:cut.orElseThrow())if(op.itemQuery.predicate.test(stack))count+=stack.count();
                            }
                            pass=count>0;
                            if(terminal){
                                if(++budget.branches>MAX_BRANCHES)throw new Limit();
                                boolean positive=op.kind.equals("if");
                                var result=positive?(pass?reply(feedback,false,"commands.execute.conditional.pass_count",number(count)):
                                        reply(true,true,"commands.execute.conditional.fail")):
                                        (pass?reply(true,true,"commands.execute.conditional.fail_count",number(count)):
                                                reply(feedback,false,"commands.execute.conditional.pass"));
                                packets.addAll(result.orElseThrow());
                                continue;
                            }
                        }else if(a.getFirst().equals("entity")){
                            var resident=plainResidentCount(a.get(1));
                            if(resident.isPresent()){
                                if(world==null)throw new IllegalArgumentException();
                                var query=resident.orElseThrow();
                                var area=query.spatial.isEmpty()?null:StockResidentSelectorArea.resolve(query.spatial,c.pos);
                                var scoreFilter=query.scoreFilter;
                                if(scoreFilter.active()&&scoreboard==null)throw new IllegalArgumentException("unowned selector scoreboard");
                                var countAll=scoreFilter.active()?world.selectorScoredResident(
                                        query.family.startsWith("#")?query.family:"minecraft:"+query.family,c.dimension,query.tags,area,scoreboard.residentSelectorFilter(scoreFilter)):query.family.startsWith("#")?
                                        world.selectorProjectileTag(query.family.substring(1),c.dimension,query.tags,area):query.spatial.isEmpty()?
                                        world.selectorStockCount("minecraft:"+query.family,query.tags):
                                        world.selectorResidentArea(c.dimension,"minecraft:"+query.family,query.tags,
                                                area);
                                if(countAll.isEmpty())throw new IllegalArgumentException("incomplete stock resident selector cut");
                                int count=(int)Math.min((long)query.limit,countAll.getAsLong());
                                pass=count>0;
                                if(terminal){
                                    if(++budget.branches>MAX_BRANCHES)throw new Limit();
                                    boolean positive=op.kind.equals("if");
                                    var result=positive?(pass?reply(feedback,false,"commands.execute.conditional.pass_count",number(count)):
                                            reply(true,true,"commands.execute.conditional.fail")):
                                            (pass?reply(true,true,"commands.execute.conditional.fail_count",number(count)):
                                                    reply(feedback,false,"commands.execute.conditional.pass"));
                                    packets.addAll(result.orElseThrow());
                                    continue;
                                }
                            }else{
                                var condition=playerCondition(a.get(1));
                                List<PreparedCohortService.Player> selected;
                                if(condition.filter.active()){
                                    if(scoreboard==null)throw new IllegalArgumentException("unowned player scoreboard");
                                    try{selected=budget.selectors(players).selectWhere(condition.base,c.source(),c.actor,scoreboard.playerSelectorFilter(condition.filter));}
                                    catch(StockPlayerSelectors.UnsupportedOption unsupported){throw new UnsupportedSelector();}
                                }else selected=select(condition.base,c,players,budget);
                                int count=selected.size();pass=count>0;
                                if(terminal){
                                    if(++budget.branches>MAX_BRANCHES)throw new Limit();
                                    boolean positive=op.kind.equals("if");
                                    var result=positive?(pass?reply(feedback,false,"commands.execute.conditional.pass_count",number(count)):
                                            reply(true,true,"commands.execute.conditional.fail")):
                                            (pass?reply(true,true,"commands.execute.conditional.fail_count",number(count)):
                                                    reply(feedback,false,"commands.execute.conditional.pass"));
                                    packets.addAll(result.orElseThrow());continue;
                                }
                            }
                        }
                        else {
                            var matched=StockWorldCommands.testBlock(c.pose(),String.join(" ",a.subList(1,4)),a.get(4),world);
                            if(matched.isEmpty()){
                                if(!forked)packets.addAll(reply(true,true,"argument.pos.unloaded").orElseThrow());
                                continue;
                            }
                            pass=matched.orElseThrow();
                            if(terminal){
                                if(++budget.branches>MAX_BRANCHES)throw new Limit();
                                boolean success=pass==op.kind.equals("if");
                                if(success||!forked)packets.addAll(reply(feedback,!success,success?"commands.execute.conditional.pass":"commands.execute.conditional.fail").orElseThrow());
                                continue;
                            }
                        }
                        if(pass==op.kind.equals("if"))next.add(c);
                    }
                    default -> throw new IllegalStateException();
                }
                if(next.size()>MAX_BRANCHES)throw new Limit();
            }
            if(terminal)return;
            contexts=next;
        }
        for(var c:contexts) {
            if(++budget.branches>MAX_BRANCHES)throw new Limit();
            if(plan.nested!=null) {
                run(plan.nested,List.of(c),players,world,access,storage,scoreboard,dispatcher,budget,feedback,forked,packets,permission,stores);
            } else if(!stores.isEmpty()){
                if(StockWorldCommands.positional(plan.command)){
                    var result=StockWorldCommands.outcomeAt(plan.command,permission,feedback,c.pose(),world,true);
                    if(result.isPresent()){
                        var outcome=result.orElseThrow();storeAll(storage,stores,outcome.success(),outcome.result());
                        if(outcome.success()||!forked)packets.addAll(outcome.packets());
                    }else if(feedback&&!forked)packets.addAll(reply(true,true,"command.unknown.command").orElseThrow());
                    continue;
                }
                var dataResult=storage.getOutcome(plan.command,permission,feedback);
                if(dataResult.isPresent()){
                    var result=dataResult.orElseThrow();
                    storeAll(storage,stores,result.success(),result.result());
                    packets.addAll(result.packets());
                }else{
                    // The sole additional typed terminal is the existing
                    // fixed-score read, never a generic command callback.
                    if(scoreboard==null)throw new IllegalArgumentException();
                    var result=scoreboard.getFixedOutcome(plan.command,permission,feedback).orElseThrow(IllegalArgumentException::new);
                    storeAll(storage,stores,result.success(),result.result());
                    if(result.success()||!forked)packets.addAll(result.packets());
                }
            } else {
                var result=dispatcher.run(plan.command,c.source(),players);
                if(result.isPresent())packets.addAll(result.orElseThrow());
                else if(feedback)packets.addAll(reply(true,true,"command.unknown.command").orElseThrow());
            }
        }
    }
    private static void storeAll(StockDataCommands storage,List<StockDataCommands.StoreQuery> stores,boolean success,int result)throws IOException{
        for(var callback:stores)storage.store(callback,success,result);
    }
    private static List<PreparedCohortService.Player> select(String token,Context c,
            List<PreparedCohortService.Player> players,Budget budget) {
        try{return budget.selectors(players).select(token,c.source(),c.actor);}
        catch(StockPlayerSelectors.UnsupportedOption unsupported){throw new UnsupportedSelector();}
    }
    private static double scale(String dimension){return dimension.equals("minecraft:the_nether")?8:1;}
    private static double axis(String token,double origin) {
        if(token.startsWith("~"))return origin+(token.length()==1?0:Double.parseDouble(token.substring(1)));
        return Double.parseDouble(token);
    }
    private static int floor(double value) {
        if(!Double.isFinite(value)||value<Integer.MIN_VALUE||value>Integer.MAX_VALUE)throw new IllegalArgumentException();
        return (int)Math.floor(value);
    }
    private static Vec3 position(List<String> a,Context c,boolean block) {
        return position(a,c.pos,c.facing,c.anchorLift(),block);
    }
    private static Vec3 position(List<String> a,Vec3 pos,AuthoritativeMovement.Angles facing,double lift,boolean block) {
        if(a.getFirst().startsWith("^")) {
            double left=local(a.get(0)),up=local(a.get(1)),forward=local(a.get(2));
            var origin=new Vec3(pos.x(),pos.y()+lift,pos.z());
            return calcite.command.CommandLocalCoordinates.position(origin,facing.pitch(),facing.yaw(),left,up,forward);
        }
        double x=axis(a.get(0),pos.x()),y=axis(a.get(1),pos.y()),z=axis(a.get(2),pos.z());
        if(!block) {
            if(a.get(0).matches("-?[0-9]+"))x+=.5;
            if(a.get(2).matches("-?[0-9]+"))z+=.5;
        }
        return new Vec3(x,y,z);
    }
    private static double local(String value){return value.length()==1?0:Double.parseDouble(value.substring(1));}

    /** Preserve the unmodified command tail and spaces inside selector arguments. */
    private static final class Words {
        final String text;int at;
        Words(String text){this.text=text;}
        boolean more(){return at<text.length();}
        String rest(){return text.substring(at);}
        String take() {
            if(!more())throw new IllegalArgumentException();
            int start=at,depth=0;char quote=0;boolean escape=false;
            while(at<text.length()) {
                char ch=text.charAt(at);
                if(quote!=0) {
                    if(escape)escape=false;
                    else if(ch=='\\')escape=true;
                    else if(ch==quote)quote=0;
                } else if(ch=='\''||ch=='"')quote=ch;
                else if(ch=='['||ch=='{'||ch=='(')depth++;
                else if(ch==']'||ch=='}'||ch==')')depth--;
                else if(ch==' '&&depth==0)break;
                at++;
            }
            if(at==start||depth!=0||quote!=0)throw new IllegalArgumentException();
            String word=text.substring(start,at);
            if(at<text.length())at++;
            return word;
        }
    }
}
