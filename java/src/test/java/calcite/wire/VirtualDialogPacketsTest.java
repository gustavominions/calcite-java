package calcite.wire;

import calcite.command.CommandParser;
import calcite.runtime.StockDialogCommand;
import calcite.world.CommandSnbtPrefix;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.ArrayList;
import static calcite.wire.NbtCodec.*;

/** Focused virtual dialog and inline input checks. */
public final class VirtualDialogPacketsTest {
    private static StringTag s(String s){return new StringTag(s);}
    private static CompoundTag c(Map<String,Tag> fields){return new CompoundTag(fields);}
    private static void check(boolean value,String message){if(!value)throw new AssertionError(message);}
    public static void main(String[] args)throws Exception {
        var fields=new LinkedHashMap<String,String>();fields.put("name","Name");
        var virtual=new DialogPackets.Virtual("confirmation","Title","Message",List.of("Yes","No"),fields);
        var packet=virtual.show(123,7);
        check(DialogPackets.read(MinecraftProtocol.State.PLAY,DialogPackets.write(MinecraftProtocol.State.PLAY,packet)).equals(packet),"wire round trip");
        var payload=c(Map.of("name",s("Alex")));
        var click=new ConfigurationPackets.CustomClickAction("calcite:dialog/123/7/1",Optional.of(payload));
        var answer=virtual.answer(123,7,click).orElseThrow();
        check(answer.button()==1&&answer.input(42).children().get("player").equals(new LongTag(42)),"answer input");
        check(virtual.answer(123,8,click).isEmpty(),"stale sequence");
        check(virtual.answer(123,7,new ConfigurationPackets.CustomClickAction(click.id(),Optional.empty())).isEmpty(),"missing fields");
        check(virtual.answer(123,7,new ConfigurationPackets.CustomClickAction(click.id(),Optional.of(c(Map.of("name",s("x".repeat(33))))))).isEmpty(),"field limit");
        UUID viewer=new UUID(0,1);
        var sent=new ArrayList<byte[]>();var callbacks=new ArrayList<CompoundTag>();
        boolean[] owned={true};
        var owner=new StockDialogCommand.VirtualDialogs(new StockDialogCommand.VirtualDialogs.Host(){
            public boolean owns(long object,UUID player){return owned[0]&&object==123&&player.equals(viewer);}
            public void answer(long object,UUID player,CompoundTag input){callbacks.add(input);}
        },(player,body)->sent.add(body));
        owner.show(123,viewer,virtual);
        var first=new ConfigurationPackets.CustomClickAction("calcite:dialog/123/1/1",Optional.of(payload));
        owned[0]=false;check(!owner.receive(viewer,42,first),"revoked owner");
        owned[0]=true;check(owner.receive(viewer,42,first)&&callbacks.size()==1,"owner callback");
        check(!owner.receive(viewer,42,first),"one-shot callback");
        owner.show(123,viewer,virtual);check(!owner.receive(viewer,42,first),"replaced dialog");
        owner.clear(123);check(sent.size()==3,"show and clear packets");
        String inline="{type:'minecraft:notice',title:'Title',inputs:[{type:'minecraft:text',key:'name',label:'Name',max_length:12}],action:{label:'OK',action:{type:'minecraft:dynamic/custom',id:'example:answer'}}}";
        var parsed=CommandSnbtPrefix.read(inline,0).orElseThrow();
        var clean=DialogPackets.prepareInline((CompoundTag)parsed.value());
        check(clean.labels().equals(List.of(s("Name"))),"input labels");
        String command="dialog show @s "+CommandSnbtPrefix.print(clean.dialog());
        check(CommandParser.parse(command,2,name->java.util.Set.of()).output().get("error")==null,"sanitized schema");
        String list="{type:'minecraft:dialog_list',title:'List',dialogs:['minecraft:example'],exit_action:{label:'Back',action:{type:'minecraft:show_dialog',dialog:{type:'minecraft:notice',title:'Nested'}}}}";
        var nested=DialogPackets.prepareInline((CompoundTag)CommandSnbtPrefix.read(list,0).orElseThrow().value());
        check(nested.nested().size()==2,"nested dialog references");
        check(CommandParser.parse("dialog show @s "+CommandSnbtPrefix.print(nested.dialog()),2,name->java.util.Set.of())
                .output().get("error")==null,"dialog list schema");
        String controls="{type:'minecraft:notice',title:'Inputs',inputs:[{type:'minecraft:boolean',key:'b',label:'B'},"+
                "{type:'minecraft:number_range',key:'n',label:'N',start:0.0f,end:4.0f,initial:2.0f},"+
                "{type:'minecraft:single_option',key:'o',label:'O',options:['a','b']}]}";
        var controlsView=DialogPackets.prepareInline((CompoundTag)CommandSnbtPrefix.read(controls,0).orElseThrow().value());
        check(controlsView.labels().size()==3,"all control labels");
        String mixed="{type:'minecraft:notice',title:'Mixed',inputs:[{type:'minecraft:single_option',key:'o',label:'O',options:['a',{id:'b',display:'Bee'}]}]}";
        var mixedView=DialogPackets.prepareInline((CompoundTag)CommandSnbtPrefix.read(mixed,0).orElseThrow().value());
        check(mixedView.labels().size()==2,"mixed option list");
        boolean rejected=false;
        try{DialogPackets.prepareInline(c(Map.of("inputs",new ListTag(10,List.of(c(Map.of("type",s("minecraft:text"),"key",s("bad-key"),"label",s("Name"))))))));}
        catch(IllegalArgumentException expected){rejected=true;}
        check(rejected,"invalid input key");
        System.out.println("VirtualDialogPacketsTest passed");
    }
}
