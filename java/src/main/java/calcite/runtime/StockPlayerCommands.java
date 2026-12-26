package calcite.runtime;

import calcite.command.StockCommandTree;
import calcite.wire.NbtCodec.*;
import calcite.wire.PlayChatPresentation;
import calcite.wire.TranslatableText;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Unsigned stock commands available to ordinary cohort players. */
public final class StockPlayerCommands {
    private StockPlayerCommands() {}
    @FunctionalInterface public interface ModeAccess {
        /** Return the IDs whose mode actually changed, in target order. */
        List<java.util.UUID> changeModes(List<java.util.UUID> targets,
                calcite.wire.PlayJoinPackets.GameMode mode)throws IOException;
    }

    /** Execute /gamemode with the same player selector context as other stock commands. */
    public static Optional<List<byte[]>> gameMode(String command,int permission,boolean feedback,
            PreparedCohortService.Player source,List<PreparedCohortService.Player> players,
            ModeAccess access)throws IOException {
        return gameMode(command,permission,feedback,source,source,players,access);
    }
    public static Optional<List<byte[]>> gameMode(String command,int permission,boolean feedback,
            PreparedCohortService.Player source,PreparedCohortService.Player executor,
            List<PreparedCohortService.Player> players,ModeAccess access)throws IOException {
        if(permission<2||permission>4||!(command.equals("gamemode")||command.startsWith("gamemode ")))
            return Optional.empty();
        var in=new StockCommandInput(command);
        in.take();
        if(!in.more())return commandReply(true,true,"command.unknown.argument");
        var mode=switch(in.take()) {
            case "survival" -> calcite.wire.PlayJoinPackets.GameMode.SURVIVAL;
            case "creative" -> calcite.wire.PlayJoinPackets.GameMode.CREATIVE;
            case "adventure" -> calcite.wire.PlayJoinPackets.GameMode.ADVENTURE;
            case "spectator" -> calcite.wire.PlayJoinPackets.GameMode.SPECTATOR;
            default -> null;
        };
        if(mode==null)return commandReply(true,true,"command.unknown.argument");
        List<PreparedCohortService.Player> targets;
        if(in.more()) {
            String selector=in.take();
            if(in.more()||!calcite.command.StockRecipeArguments.validSelector(selector))
                return commandReply(true,true,"command.unknown.argument");
            try{targets=calcite.command.StockPlayerSelectors.select(selector,source,players,executor);}
            catch(calcite.command.StockPlayerSelectors.UnsupportedOption unsupported) {
                var text=new CompoundTag(Map.of("text",new StringTag(unsupported.getMessage()),"color",new StringTag("red")));
                return Optional.of(List.of(new PlayChatPresentation.SystemMessage(text,false).encode()));
            }
        }else targets=executor==null?List.of():List.of(executor);
        if(targets.isEmpty())return commandReply(true,true,"argument.entity.notfound.player");
        var changed=access.changeModes(targets.stream().map(PreparedCohortService.Player::id).toList(),mode);
        var changedSet=java.util.Set.copyOf(changed);
        if(changedSet.isEmpty())return commandReply(true,true,"commands.gamemode.failure");
        if(!feedback)return Optional.of(List.of());
        var modeText=new TranslatableText("gameMode."+mode.name().toLowerCase(java.util.Locale.ROOT)).toNbt();
        var packets=new ArrayList<byte[]>();
        for(var target:targets)if(changedSet.contains(target.id())) {
            boolean self=executor!=null&&target.id().equals(executor.id());
            var args=self?List.<TranslatableText.Argument>of(new TranslatableText.Text(modeText)):
                    List.<TranslatableText.Argument>of(new TranslatableText.Text(new StringTag(target.name())),
                            new TranslatableText.Text(modeText));
            packets.add(systemText(new TranslatableText(self?"commands.gamemode.success.self":"commands.gamemode.success.other",
                    Optional.empty(),args)));
        }
        return Optional.of(List.copyOf(packets));
    }
    public record World(long seed,String difficulty) {
        public World {
            if(!List.of("peaceful","easy","normal","hard").contains(difficulty))
                throw new IllegalArgumentException("invalid difficulty");
        }
    }
    @FunctionalInterface public interface SprintReporter {
        void finished(TickRate.Report report)throws IOException;
    }
    /** CAL-360 controls with the cohort's existing operator policy. */
    public static Optional<List<byte[]>> tickControl(String command,int permission,boolean feedback,TickRate rate,
            java.util.function.IntConsumer publishStep,java.util.function.Consumer<TickRate.Snapshot> publishState,
            SprintReporter reportSprint,java.util.function.IntConsumer bringAutosaveForward)throws IOException {
        if(permission<3||permission>4)return Optional.empty();
        if(command.equals("tick query"))return Optional.of(feedback?tickQuery(rate.work()):List.of());
        if(command.startsWith("tick rate ")){
            var parsed=calcite.command.CommandParser.floatArgument(command.substring(10),1f,10000f);
            if(parsed.isEmpty())return Optional.empty();
            float value=parsed.orElseThrow();
            rate.setRate(value);
            bringAutosaveForward.accept(rate.autosaveInterval(false));
            publishState.accept(rate.snapshot());
            return commandReply(feedback,false,"commands.tick.rate.success",decimal(value));
        }
        if(command.equals("tick sprint stop")){
            if(!rate.sprintHasWork())return commandReply(true,true,"commands.tick.sprint.stop.fail");
            finishSprint(rate,reportSprint,publishState,bringAutosaveForward);
            return commandReply(feedback,false,"commands.tick.sprint.stop.success");
        }
        if(command.startsWith("tick sprint ")){
            var parsed=calcite.command.CommandParser.timeTicks(command.substring(12),1);
            if(parsed.isEmpty())return Optional.empty();
            boolean replaced=rate.sprint(parsed.getAsInt());
            publishState.accept(rate.snapshot());
            if(!feedback)return Optional.of(List.of());
            var running=systemText(new TranslatableText("commands.tick.status.sprinting"));
            return Optional.of(replaced?List.of(systemText(new TranslatableText("commands.tick.sprint.stop.success")),running)
                    :List.of(running));
        }
        if(command.equals("tick freeze")||command.equals("tick unfreeze")){
            boolean freeze=command.equals("tick freeze");
            if(freeze){
                if(rate.sprintHasWork()){
                    finishSprint(rate,reportSprint,publishState,bringAutosaveForward);
                }
                if(rate.stopStepping())publishStep.accept(0);
            }
            rate.setFrozen(freeze);
            publishState.accept(rate.snapshot());
            return commandReply(feedback,false,freeze?"commands.tick.status.frozen":"commands.tick.status.running");
        }
        if(command.equals("tick step stop")){
            if(!rate.stopStepping())return commandReply(true,true,"commands.tick.step.stop.fail");
            publishStep.accept(0);
            return commandReply(feedback,false,"commands.tick.step.stop.success");
        }
        int ticks;
        if(command.equals("tick step"))ticks=1;
        else if(command.startsWith("tick step ")){
            var parsed=calcite.command.CommandParser.timeTicks(command.substring(10),1);
            if(parsed.isEmpty())return Optional.empty();
            ticks=parsed.getAsInt();
        }else return Optional.empty();
        if(!rate.step(ticks))return commandReply(true,true,"commands.tick.step.fail");
        publishStep.accept(ticks);
        return commandReply(feedback,false,"commands.tick.step.success",new TranslatableText.Number(new IntTag(ticks)));
    }
    private static void finishSprint(TickRate rate,SprintReporter reportSprint,
            java.util.function.Consumer<TickRate.Snapshot> publishState,
            java.util.function.IntConsumer bringAutosaveForward)throws IOException {
        reportSprint.finished(rate.finishSprint());
        publishState.accept(rate.snapshot());
        bringAutosaveForward.accept(rate.autosaveInterval(false));
    }

    static byte[] sprintAdminReport(TickRate.Report report)throws IOException {
        var text=new TranslatableText("commands.tick.sprint.report",Optional.empty(),List.of(
                new TranslatableText.Number(new IntTag(report.ticksPerSecond())),
                new TranslatableText.Text(new StringTag(report.millisecondsPerTick()))));
        var admin=new TranslatableText("chat.type.admin",Optional.empty(),List.of(
                new TranslatableText.Text(new StringTag("Server")),new TranslatableText.Text(text.toNbt()))).toNbt();
        var fields=new java.util.HashMap<>(admin.children());
        fields.put("color",new StringTag("gray"));
        fields.put("italic",new ByteTag((byte)1));
        return new PlayChatPresentation.SystemMessage(new CompoundTag(fields),false).encode();
    }
    private static byte[] systemText(TranslatableText text)throws IOException {
        return new PlayChatPresentation.SystemMessage(text.toNbt(),false).encode();
    }
    private static List<byte[]> tickQuery(TickRate.Work work)throws IOException {
        String mode=work.sprinting()?"sprinting":work.frozen()?"frozen":work.average()>work.target()?"lagging":"running";
        var status=new TranslatableText("commands.tick.status."+mode);
        var target=decimal(work.rate());
        var average=millis(work.average());
        var rate=work.sprinting()
                ?new TranslatableText("commands.tick.query.rate.sprinting",Optional.empty(),List.of(target,average))
                :new TranslatableText("commands.tick.query.rate.running",Optional.empty(),
                        List.of(target,average,millis(work.target())));
        var percentiles=new TranslatableText("commands.tick.query.percentiles",Optional.empty(),
                List.of(millis(work.p50()),millis(work.p95()),millis(work.p99()),new TranslatableText.Number(new IntTag(100))));
        var packets=new ArrayList<byte[]>(3);
        for(var text:List.of(status,rate,percentiles))
            packets.add(systemText(text));
        return List.copyOf(packets);
    }
    private static TranslatableText.Text millis(long nanos){return decimal((float)nanos/1_000_000f);}
    private static TranslatableText.Text decimal(float number){
        return new TranslatableText.Text(new StringTag(String.format(java.util.Locale.ROOT,"%.1f",(double)number)));
    }
    private static Optional<List<byte[]>> commandReply(boolean feedback,boolean failed,String key,
            TranslatableText.Argument... args)throws IOException {
        if(!feedback)return Optional.of(List.of());
        Tag message=new TranslatableText(key,Optional.empty(),List.of(args)).toNbt();
        if(failed)message=new CompoundTag(Map.of("text",new StringTag(""),"color",new StringTag("red"),
                "extra",new ListTag(10,List.of(message))));
        return Optional.of(List.of(new PlayChatPresentation.SystemMessage(message,false).encode()));
    }
    private static final String CLOCK_REGISTRY="minecraft:world_clock";

    /** The stock named selector may only route to a world-owned clock and an implemented time verb. */
    public static Optional<List<byte[]>> namedTime(String command,int permission,boolean feedback,String dimension,
            calcite.wire.PinnedVanillaRegistrySnapshot registries,PreparedCohortService.TicketedWorld world,
            PreparedCohortService.CommandAccess access)throws IOException {
        return namedTime(command,permission,feedback,dimension,registries,world,access,null);
    }
    public static Optional<List<byte[]>> namedTime(String command,int permission,boolean feedback,String dimension,
            calcite.wire.PinnedVanillaRegistrySnapshot registries,PreparedCohortService.TicketedWorld world,
            PreparedCohortService.CommandAccess access,PreparedCohortService.Player source)throws IOException {
        if(permission<2||permission>4||!command.startsWith("time of "))return Optional.empty();
        int end=command.indexOf(' ',8);
        if(end<0)return Optional.empty();
        String token=command.substring(8,end);
        if(token.length()>128||!token.matches("(?:[a-z0-9_.-]*:)?[a-z0-9_./-]+"))return Optional.empty();
        String name=token.indexOf(':')<0?"minecraft:"+token:token.startsWith(":")?"minecraft"+token:token;
        String action="time "+command.substring(end+1);
        var control=timeControl(action,permission);
        var edit=timeEdit(action,permission);
        var marker=world.stockTimeMarkersAvailable()?timeMarker(action,permission):Optional.<String>empty();
        var timeline=world.stockTimeMarkersAvailable()?timelineQuery(action,permission):Optional.<TimelineQuery>empty();
        boolean query=action.equals("time query time");
        if(control.isEmpty()&&edit.isEmpty()&&marker.isEmpty()&&timeline.isEmpty()&&!query)return Optional.empty();
        if(!registries.verifiedExport()||(!name.equals("minecraft:overworld")&&!name.equals("minecraft:the_end"))
                ||registries.networkId(CLOCK_REGISTRY,name).isEmpty())
            return commandReply(true,true,"argument.resource.not_found",
                    new TranslatableText.Text(new StringTag(name)),new TranslatableText.Text(new StringTag(CLOCK_REGISTRY)));
        var clock=world.commandClock(dimension,name,!query);
        if(clock.isEmpty()||!clock.orElseThrow().name().equals(name))return Optional.of(noClock(dimension));
        if(control.isPresent())return Optional.of(applyTimeControl(control.orElseThrow(),clock,dimension,world,access,feedback));
        if(edit.isPresent())return Optional.of(applyTimeEdit(edit.orElseThrow(),clock,dimension,world,access,feedback));
        if(marker.isPresent())return Optional.of(applyTimeMarker(marker.orElseThrow(),clock,dimension,world,access,feedback,source));
        if(timeline.isPresent())return Optional.of(applyTimelineQuery(timeline.orElseThrow(),clock,dimension,registries,world,feedback));
        var selected=clock.orElseThrow();
        return commandReply(feedback,false,"commands.time.query.absolute",new TranslatableText.Text(new StringTag(name)),
                new TranslatableText.Number(new LongTag(selected.totalTicks())));
    }

    public sealed interface TimeControl permits TimePause,TimeRate {}
    public record TimePause(boolean pause) implements TimeControl {}
    public record TimeRate(float rate) implements TimeControl {}

    public static Optional<TimeControl> timeControl(String command,int permission) {
        if(permission<2||permission>4)return Optional.empty();
        return switch(command){
            case "time pause" -> Optional.of(new TimePause(true));
            case "time resume" -> Optional.of(new TimePause(false));
            default -> command.startsWith("time rate ")
                    ?calcite.command.CommandParser.floatArgument(command.substring(10),0.00001f,1000f).map(TimeRate::new)
                    :Optional.empty();
        };
    }

    public static List<byte[]> applyTimeControl(TimeControl control,Optional<calcite.world.SavedWorldClocks.Clock> clock,
            String dimension,PreparedCohortService.TicketedWorld world,PreparedCohortService.CommandAccess access,
            boolean feedback)throws IOException {
        if(clock.isEmpty())return noClock(dimension);
        String name=clock.orElseThrow().name();
        var named=new TranslatableText.Text(new StringTag(name));
        if(control instanceof TimePause pause){
            String action=pause.pause()?"pause":"resume";
            if(!world.pauseClock(name,pause.pause()))return commandReply(true,true,
                    "commands.time."+action+(pause.pause()?".already_paused":".already_running"),named).orElseThrow();
            access.publishClockChanges();
            return commandReply(feedback,false,"commands.time."+action,named).orElseThrow();
        }
        float rate=((TimeRate)control).rate();
        var number=new TranslatableText.Number(new FloatTag(rate));
        if(!world.rateClock(name,rate))
            return commandReply(true,true,"commands.time.rate.already_same",named,number).orElseThrow();
        access.publishClockChanges();
        return commandReply(feedback,false,"commands.time.rate",named,number).orElseThrow();
    }
    public record TimeEdit(boolean add,int amount) {}
    public static Optional<calcite.wire.PlayJoinPackets.Difficulty> difficultyEdit(String command,int permission) {
        if(permission<2||permission>4||!command.startsWith("difficulty "))return Optional.empty();
        return switch(command.substring(11)) {
            case "peaceful" -> Optional.of(calcite.wire.PlayJoinPackets.Difficulty.PEACEFUL);
            case "easy" -> Optional.of(calcite.wire.PlayJoinPackets.Difficulty.EASY);
            case "normal" -> Optional.of(calcite.wire.PlayJoinPackets.Difficulty.NORMAL);
            case "hard" -> Optional.of(calcite.wire.PlayJoinPackets.Difficulty.HARD);
            default -> Optional.empty();
        };
    }
    public static List<byte[]> difficultyChange(calcite.wire.PlayJoinPackets.Difficulty wanted,
            boolean changed,boolean feedback)throws IOException {
        if(changed&&!feedback)return List.of();
        var name=new TranslatableText("options.difficulty."+wanted.name().toLowerCase(java.util.Locale.ROOT)).toNbt();
        var result=new TranslatableText(changed?"commands.difficulty.success":"commands.difficulty.failure",
                Optional.empty(),List.of(new TranslatableText.Text(name))).toNbt();
        return List.of(new PlayChatPresentation.SystemMessage(result,false).encode());
    }
    /** Parse the stock time units and bounds before asking the owner to change a clock. */
    public static Optional<TimeEdit> timeEdit(String command,int permission) {
        if(permission<2||permission>4)return Optional.empty();
        var parts=command.split(" ",-1);
        if(parts.length!=3||!parts[0].equals("time"))return Optional.empty();
        boolean add=parts[1].equals("add");
        if(!add&&!parts[1].equals("set"))return Optional.empty();
        try {
            String token=parts[2];int factor=1;
            if(token.endsWith("d")||token.endsWith("s")||token.endsWith("t")) {
                char unit=token.charAt(token.length()-1);token=token.substring(0,token.length()-1);
                factor=unit=='d'?24000:unit=='s'?20:1;
            }
            if(!token.matches("-?[0-9.]+"))return Optional.empty();
            double value=Double.parseDouble(token);
            if(!Double.isFinite(value))return Optional.empty();
            long ticks=Math.round(value*factor);
            if(ticks<Integer.MIN_VALUE||ticks>Integer.MAX_VALUE||!add&&ticks<0)return Optional.empty();
            return Optional.of(new TimeEdit(add,(int)ticks));
        } catch(NumberFormatException invalid) { return Optional.empty(); }
    }
    public record TimelineQuery(String name,boolean repetitions) {}
    public static Optional<TimelineQuery> timelineQuery(String command,int permission){
        if(permission<2||permission>4||!command.startsWith("time query "))return Optional.empty();
        var parts=command.split(" ",-1);
        if(parts.length<3||parts.length>4||parts.length==4&&!parts[3].equals("repetition"))return Optional.empty();
        String token=parts[2];
        if(token.equals("time")||token.equals("gametime")||token.length()>128
                ||!token.matches("(?:[a-z0-9_.-]*:)?[a-z0-9_./-]+"))return Optional.empty();
        String name=token.indexOf(':')<0?"minecraft:"+token:token.startsWith(":")?"minecraft"+token:token;
        return Optional.of(new TimelineQuery(name,parts.length==4));
    }

    public static List<byte[]> applyTimelineQuery(TimelineQuery query,Optional<calcite.world.SavedWorldClocks.Clock> clock,
            String dimension,calcite.wire.PinnedVanillaRegistrySnapshot registry,PreparedCohortService.TicketedWorld world,
            boolean feedback)throws IOException {
        String name=query.name();
        var named=new TranslatableText.Text(new StringTag(name));
        if(!registry.verifiedExport()||registry.networkId("minecraft:timeline",name).isEmpty())
            return commandReply(true,true,"argument.resource.not_found",named,
                    new TranslatableText.Text(new StringTag("minecraft:timeline"))).orElseThrow();
        if(clock.isEmpty())return noClock(dimension);
        var reading=world.stockTimeline(name);
        if(reading.isEmpty())throw new IOException("verified timeline unavailable in stock world");
        var t=reading.orElseThrow();
        String chosen=clock.orElseThrow().name();
        if(!chosen.equals(t.clock()))return commandReply(true,true,"commands.time.wrong_timeline_for_clock",named,
                new TranslatableText.Text(new StringTag(chosen))).orElseThrow();
        long value=query.repetitions()?t.periodCount():t.currentTicks();
        return commandReply(feedback,false,query.repetitions()?"commands.time.query.timeline.repetitions":"commands.time.query.timeline",
                named,new TranslatableText.Number(new LongTag(value))).orElseThrow();
    }

    /** Native time set first tries a numeric time, then a resource_location marker. */
    public static Optional<String> timeMarker(String command,int permission){
        if(permission<2||permission>4||!command.startsWith("time set ")||timeEdit(command,permission).isPresent())
            return Optional.empty();
        String token=command.substring(9);
        if(token.length()>128||!token.matches("(?:[a-z0-9_.-]*:)?[a-z0-9_./-]+"))return Optional.empty();
        return Optional.of(token.indexOf(':')<0?"minecraft:"+token:token.startsWith(":")?"minecraft"+token:token);
    }
    public static List<byte[]> applyTimeMarker(String marker,Optional<calcite.world.SavedWorldClocks.Clock> clock,
            String dimension,PreparedCohortService.TicketedWorld world,PreparedCohortService.CommandAccess access,
            boolean feedback)throws IOException {
        return applyTimeMarker(marker,clock,dimension,world,access,feedback,null);
    }
    public static List<byte[]> applyTimeMarker(String marker,Optional<calcite.world.SavedWorldClocks.Clock> clock,
            String dimension,PreparedCohortService.TicketedWorld world,PreparedCohortService.CommandAccess access,
            boolean feedback,PreparedCohortService.Player source)throws IOException {
        if(clock.isEmpty())return noClock(dimension);
        String name=clock.orElseThrow().name();
        var result=world.moveTimeMarker(name,marker);
        access.publishClockChanges();
        var named=new TranslatableText.Text(new StringTag(name));
        var marked=new TranslatableText.Text(new StringTag(marker));
        return switch(result){
            case MISSING->commandReply(true,true,"commands.time.no_time_marker_found",marked,named).orElseThrow();
            case ALREADY->commandReply(true,true,"commands.time.set.already_at_time_marker",named,marked).orElseThrow();
            case MOVED->{
                if(!feedback)yield List.of();
                var message=new TranslatableText("commands.time.set.time_marker",Optional.empty(),List.of(named,marked)).toNbt();
                if(source!=null){
                    var admin=new TranslatableText("chat.type.admin",Optional.empty(),List.of(
                            new TranslatableText.Text(new StringTag(source.name())),new TranslatableText.Text(message))).toNbt();
                    var fields=new java.util.HashMap<>(admin.children());
                    fields.put("color",new StringTag("gray"));
                    fields.put("italic",new ByteTag((byte)1));
                    access.notifyAdmins(source.id(),new PlayChatPresentation.SystemMessage(new CompoundTag(fields),false).encode());
                }
                yield List.of(new PlayChatPresentation.SystemMessage(message,false).encode());
            }
        };
    }
    public static List<byte[]> applyTimeEdit(TimeEdit edit,Optional<calcite.world.SavedWorldClocks.Clock> clock,
            String dimension,PreparedCohortService.TicketedWorld world,PreparedCohortService.CommandAccess access,
            boolean feedback)throws IOException {
        if(clock.isEmpty())return noClock(dimension);
        var change=world.changeClock(clock.orElseThrow().name(),edit.add(),edit.amount());
        if(change.changed())access.publishClockChanges();
        return timeChange(edit,change,feedback);
    }
    private static List<byte[]> timeChange(TimeEdit edit,PreparedCohortService.TicketedWorld.ClockChange result,
            boolean feedback)throws IOException {
        String key=result.changed()?"commands.time.set.absolute":"commands.time.set.already_at_time";
        if(result.changed()&&!feedback)return List.of();
        Tag number=edit.add()?new LongTag(result.value()):new IntTag(edit.amount());
        var message=new TranslatableText(key,Optional.empty(),List.of(
                new TranslatableText.Text(new StringTag(result.name())),new TranslatableText.Number(number))).toNbt();
        return List.of(new PlayChatPresentation.SystemMessage(message,false).encode());
    }
    public static List<byte[]> noClock(String dimension)throws IOException {
        var message=new TranslatableText("commands.time.no_default_clock",Optional.empty(),
                List.of(new TranslatableText.Text(new StringTag(dimension)))).toNbt();
        return List.of(new PlayChatPresentation.SystemMessage(message,false).encode());
    }

    /** Native seed_of(source.dim): prefer the generation owner of the effective
     * command dimension, including a nested execute context, over the server seed. */
    public static Optional<List<byte[]>> execute(String command,List<PreparedCohortService.Player> players,
            int capacity,boolean feedback,int permission,World serverWorld,long gameTime,String dimension,
            Optional<calcite.world.SavedWorldClocks.Clock> clock,PreparedCohortService.TicketedWorld owner)throws IOException {
        World effective=command.equals("seed")&&permission>=2&&feedback
                ?new World(owner.generationSeed(dimension).orElse(serverWorld.seed()),serverWorld.difficulty()):serverWorld;
        return execute(command,players,capacity,feedback,permission,effective,gameTime,dimension,clock);
    }

    public static Optional<List<byte[]>> execute(String command,List<PreparedCohortService.Player> players,
            int capacity,boolean feedback,int permission,World world,long gameTime,String dimension,
            Optional<calcite.world.SavedWorldClocks.Clock> clock)throws IOException {
        if(capacity<1||players.size()>capacity)throw new IllegalArgumentException("invalid cohort capacity");
        if(permission<0||permission>4)throw new IllegalArgumentException("invalid operator level");
        if(permission>=2&&(command.equals("seed")||command.equals("difficulty")||
                command.equals("time query gametime")||command.equals("time query time"))) {
            if(command.startsWith("time query ")&&clock.isEmpty()) {
                var failure=new TranslatableText("commands.time.no_default_clock",Optional.empty(),
                        List.of(new TranslatableText.Text(new StringTag(dimension)))).toNbt();
                return Optional.of(List.of(new PlayChatPresentation.SystemMessage(failure,false).encode()));
            }
            if(!feedback)return Optional.of(List.of());
            Tag result;
            if(command.equals("seed")) {
                String seed=Long.toString(world.seed());
                var shown=new CompoundTag(Map.of("text",new StringTag(seed),"color",new StringTag("green"),
                        "insertion",new StringTag(seed),"click_event",new CompoundTag(Map.of(
                                "action",new StringTag("copy_to_clipboard"),"value",new StringTag(seed))),
                        "hover_event",new CompoundTag(Map.of("action",new StringTag("show_text"),
                                "value",new TranslatableText("chat.copy.click").toNbt()))));
                var bracketed=new TranslatableText("chat.square_brackets",Optional.empty(),
                        List.of(new TranslatableText.Text(shown))).toNbt();
                result=new TranslatableText("commands.seed.success",Optional.empty(),
                        List.of(new TranslatableText.Text(bracketed))).toNbt();
            } else if(command.equals("difficulty")) {
                var difficulty=new TranslatableText("options.difficulty."+world.difficulty()).toNbt();
                result=new TranslatableText("commands.difficulty.query",Optional.empty(),
                        List.of(new TranslatableText.Text(difficulty))).toNbt();
            } else if(command.equals("time query time")) {
                var current=clock.orElseThrow();
                result=new TranslatableText("commands.time.query.absolute",Optional.empty(),List.of(
                        new TranslatableText.Text(new StringTag(current.name())),
                        new TranslatableText.Number(new LongTag(current.totalTicks())))).toNbt();
            } else result=new TranslatableText("commands.time.query.gametime",Optional.empty(),
                    List.of(new TranslatableText.Number(new LongTag(gameTime)))).toNbt();
            return Optional.of(List.of(new PlayChatPresentation.SystemMessage(result,false).encode()));
        }
        if(command.equals("list")||command.equals("list uuids")) {
            if(!feedback)return Optional.of(List.of());
            boolean ids=command.equals("list uuids");
            var names=new ArrayList<Tag>();
            for(var player:players) {
                Tag name=new StringTag(player.name());
                if(ids)name=new TranslatableText("commands.list.nameAndId",Optional.empty(),List.of(
                        new TranslatableText.Text(name),new TranslatableText.Text(new StringTag(player.id().toString())))).toNbt();
                names.add(name);
            }
            var message=new TranslatableText("commands.list.players",Optional.empty(),List.of(
                    new TranslatableText.Number(new IntTag(players.size())),
                    new TranslatableText.Number(new IntTag(capacity)),new TranslatableText.Text(format(names)))).toNbt();
            return Optional.of(List.of(new PlayChatPresentation.SystemMessage(message,false).encode()));
        }
        if(command.equals("help")||command.startsWith("help ")) {
            Optional<List<String>> lines;
            try {
                if(permission>=2&&command.equals("help")) {
                    var all=new ArrayList<>(StockCommandTree.ordinaryHelp(1));
                    all.addAll(List.of("/seed","/difficulty [peaceful|easy|normal|hard]","/time (set|add|query)",
                            "/give <targets> <item> [<count>]","/gamemode <mode> [<targets>]"));
                    lines=Optional.of(List.copyOf(all));
                } else if(permission>=2&&command.startsWith("help ")) {
                    lines=switch(command.substring(5)) {
                        case "seed","time query time","time query gametime" -> Optional.of(List.of());
                        case "difficulty" -> Optional.of(List.of("/difficulty (peaceful|easy|normal|hard)"));
                        case "time" -> Optional.of(List.of("/time (set|add|query)"));
                        case "time set","time add" -> Optional.of(List.of("/"+command.substring(5)+" <time>"));
                        case "time query" -> Optional.of(List.of("/time query time","/time query gametime"));
                        case "give" -> Optional.of(List.of("/give <targets> <item> [<count>]"));
                        case "gamemode" -> Optional.of(List.of("/gamemode (survival|creative|adventure|spectator) [<targets>]"));
                        default -> StockCommandTree.ordinaryHelp(1,command.substring(5));
                    };
                } else lines=command.equals("help")?Optional.of(StockCommandTree.ordinaryHelp(Math.min(permission,1)))
                        :StockCommandTree.ordinaryHelp(Math.min(permission,1),command.substring(5));
            } catch(calcite.command.CommandParser.UnsupportedArgument unavailable) {
                lines=Optional.empty();
            }
            if(lines.isEmpty()) {
                var failure=new CompoundTag(Map.of("text",new StringTag(""),"color",new StringTag("red"),
                        "extra",new ListTag(10,List.of(new TranslatableText("commands.help.failed").toNbt()))));
                return Optional.of(List.of(new PlayChatPresentation.SystemMessage(failure,false).encode()));
            }
            if(!feedback)return Optional.of(List.of());
            var packets=new ArrayList<byte[]>();
            for(String line:lines.orElseThrow())
                packets.add(new PlayChatPresentation.SystemMessage(new StringTag(line),false).encode());
            return Optional.of(List.copyOf(packets));
        }
        return Optional.empty();
    }

    private static Tag format(List<Tag> names) {
        if(names.isEmpty())return new StringTag("");
        if(names.size()==1)return names.getFirst();
        var extra=new ArrayList<Tag>();
        for(var name:names) {
            if(!extra.isEmpty())extra.add(new CompoundTag(Map.of("text",new StringTag(", "),"color",new StringTag("gray"))));
            extra.add(name instanceof CompoundTag?name:new CompoundTag(Map.of("text",name)));
        }
        return new CompoundTag(Map.of("text",new StringTag(""),"extra",new ListTag(10,extra)));
    }
}
