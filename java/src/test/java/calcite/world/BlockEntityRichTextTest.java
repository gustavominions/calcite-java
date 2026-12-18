package calcite.world;

import java.util.List;
import java.util.Map;
import java.util.Set;

public final class BlockEntityRichTextTest {
    public static void main(String[] args) {
        var sign=load("sign","{front_text:{messages:[{text:\"one\",color:\"#33aa77\"},[a,\"b\"],{score:{name:\"#tester\",objective:\"test\"}},\"four\"]},is_waxed:0.5f}");
        assert text(sign).contains("color:\"#33AA77\",text:\"one\"");
        assert text(sign).contains("{extra:[\"b\"],text:\"a\"}") && text(sign).contains("is_waxed:0b");

        var partial=load("hanging_sign","{back_text:{messages:[{text:q,color:\"bad\"},second,third,fourth],filtered_messages:[second],color:blue,has_glowing_text:0.5f},allow_op_features:256}");
        assert text(partial).contains("color:\"blue\",has_glowing_text:1b,messages:[\"q\",\"second\",\"third\",\"fourth\"]");
        assert !text(partial).contains("allow_op_features") && !text(partial).contains("filtered_messages");
        assert ((List<?>)partial.get("problems")).size()==1;

        var banner=load("banner","{CustomName:{translate:\"block.minecraft.banner\"},patterns:[{pattern:circle,color:cyan},{pattern:\"qa:unknown\",color:green}]}");
        assert text(banner).contains("patterns:[{color:\"cyan\",pattern:\"minecraft:circle\"}]");
        assert ((List<?>)banner.get("problems")).getFirst().toString().endsWith("qa:unknown from registry minecraft:banner_pattern");

        var skull=load("skull","{profile:{name:\"Alex\",model:slim},note_block_sound:\"block.note_block.harp\",custom_name:{text:q,bold:1s}}");
        assert text(skull).contains("profile:{model:\"slim\",name:\"Alex\"}");
        assert text(skull).contains("note_block_sound:\"minecraft:block.note_block.harp\"");

        var command=load("command_block","{Command:\"say inert QA only\",LastOutput:\"stale\",TrackOutput:256,LastExecution:5.75d,UpdateLastExecution:true}");
        assert text(command).contains("Command:\"say inert QA only\"") && !text(command).contains("LastOutput");
        assert text(command).contains("LastExecution:5L");

        var table=load("enchanting_table","{CustomName:{sprite:\"item/quartz\",fallback:{translate:\"qa.name\",with:[5,\"v\"]}}}");
        assert text(table).contains("sprite:\"minecraft:item/quartz\"");
        assert text(table).contains("with:[5,\"v\"]");

        try {
            BlockEntitySaveOracle.run(Map.of("id","minecraft:banner","snbt","{patterns:[{pattern:circle,color:red}]}"));
            throw new AssertionError("unverified named patterns accepted");
        } catch (UnsupportedOperationException expected) {
            assert expected.getMessage().contains("authenticated registry data");
        }
    }
    private static Map<String,Object> load(String kind,String data) {
        return BlockEntitySaveOracle.run(Map.of("id","minecraft:"+kind,"snbt",data,"problems",true),
                id -> id.equals("minecraft:banner_pattern")?Set.of("minecraft:circle"):null);
    }
    private static String text(Map<String,Object> reply) { return reply.get("snbt").toString(); }
}
