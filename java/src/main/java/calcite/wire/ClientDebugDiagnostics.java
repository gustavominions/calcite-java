package calcite.wire;

// Native MIT Calcite server/network.calx::client_about, packet_error and
// plugin/escape.calx::escaped (CAL-3047). Copyright (c) 2026 Aaen Studios.

/** Native client debug state errors, not arbitrary decoder exceptions.
 * Retain the wire disconnect key and quote only native diagnostic fields. */
public final class ClientDebugDiagnostics {
    private ClientDebugDiagnostics(){}
    private static final class StateFailure extends IllegalStateException {
        StateFailure(String message){super(message);}
    }
    static ProtocolException rejected(String raw){
        String problem=escape(raw);
        return new ProtocolException(problem,new StateFailure(problem));
    }
    public static boolean stateFailure(Throwable problem){
        return problem instanceof ProtocolException&&problem.getCause() instanceof StateFailure;
    }
    /** About's mod-list shape must already be validated before the
     * existing registered callback; malformed input still follows the
     * existing scheduled rejection and limits, never a new guest route. */
    public static boolean callbackReady(ConfigurationPackets.CustomPayload payload){
        if(!payload.channel().equals("minecraft:mod_list"))return true;
        // The native typed debug owner may accept more than the old raw
        // channel limit. Existing registered callbacks retain that limit.
        if(payload.size()>32767)return false;
        try{ClientDebugInfo.validate(payload.bytes());return true;}
        catch(ProtocolException malformed){return false;}
    }
    public static void report(ConfigurationPackets.CustomPayload payload,ProtocolException problem){
        if(!stateFailure(problem))return;
        String shown="serverbound/minecraft:custom_payload";
        if(payload.channel().equals("minecraft:brand")){
            try{
                var in=new PacketReader(payload.bytes());String brand=in.string(32767);in.finish();
                shown="ServerboundCustomPayloadPacket[payload=BrandPayload[brand="+escape(brand)+"]]";
            }catch(ProtocolException malformed){/* existing generic packet label */}
        }
        System.err.println("Failed to handle packet "+shown+", suppressing error\njava.lang.IllegalStateException: "+problem.getMessage());
    }
    public static void lost(String verifiedProfile,Throwable problem){
        if(stateFailure(problem))System.err.println(escape(verifiedProfile)+" lost connection: Network Protocol Error");
    }
    /** Native Unicode 16 invisible and terminal-affecting character set;
     * explicit codepoint escapes avoid forged lines or reordered fields. */
    public static String escape(String text){
        var out=new StringBuilder();
        text.codePoints().forEach(c->{
            if(c=='\\')out.append("\\\\");
            else if(hidden(c))out.append("\\u{").append(Integer.toHexString(c).toUpperCase(java.util.Locale.ROOT)).append('}');
            else out.appendCodePoint(c);
        });
        return out.toString();
    }
    private static boolean hidden(int c){
        if(c<0x20||c>=0x7f&&c<=0x9f||c==0xa7||c==0x2028||c==0x2029||c>=0xfff9&&c<=0xfffb)return true;
        return c==0xad||c==0x34f||c==0x61c||c==0x115f||c==0x1160||c==0x17b4||c==0x17b5
                ||c>=0x180b&&c<=0x180f||c>=0x200b&&c<=0x200f||c>=0x202a&&c<=0x202e||c>=0x2060&&c<=0x206f
                ||c==0x3164||c>=0xfe00&&c<=0xfe0f||c==0xfeff||c==0xffa0||c>=0xfff0&&c<=0xfff8
                ||c>=0x1bca0&&c<=0x1bca3||c>=0x1d173&&c<=0x1d17a||c>=0xe0000&&c<=0xe0fff;
    }
}
