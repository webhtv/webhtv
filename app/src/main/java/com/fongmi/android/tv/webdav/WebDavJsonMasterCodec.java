package com.fongmi.android.tv.webdav;

import com.google.gson.*;
import com.google.gson.stream.*;
import java.io.*;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.*;

final class WebDavJsonMasterCodec {
    private static final String FORMAT="webhtv-webdav-master";
    private static final int MAX_JSON_DEPTH = 64;
    private static final int MAX_JSON_NODES = 1_000_000;
    private static final int CHECK_INTERVAL = 256;
    private static final Gson GSON=new GsonBuilder().disableHtmlEscaping().serializeNulls().create();
    private WebDavJsonMasterCodec() {}

    private static final class ParseBudget { int nodes; }

    static byte[] encode(WebDavJsonMaster master, WebDavCrypto.Check check) throws IOException {
        check.run(); WebDavJsonMaster.validate(master);
        JsonObject root=new JsonObject(); root.add("entries",new JsonArray()); root.addProperty("format",FORMAT); root.addProperty("generation",master.state.generation); root.add("historyDeletes",new JsonArray()); root.add("packages",new JsonArray()); root.add("retired",new JsonArray()); root.addProperty("version",1);
        JsonArray entries=new JsonArray();
        for(Map.Entry<String,WebDavProtocolState.Entry> item:master.state.entries.entrySet()) {
            check.run(); JsonObject e=new JsonObject(); e.addProperty("key",item.getKey()); e.addProperty("module",item.getValue().module.id()); JsonArray versions=new JsonArray();
            for(WebDavProtocolState.Version v:item.getValue().versions) {
                check.run(); JsonObject o=new JsonObject(); o.addProperty("id",v.id); JsonObject clock=new JsonObject(); for(Map.Entry<String,Long> c:v.clock.entrySet())clock.addProperty(c.getKey(),c.getValue()); o.add("clock",clock);
                if(v.object==null)o.add("object",JsonNull.INSTANCE);else o.addProperty("object",v.object);
                if(v.hash==null)o.add("hash",JsonNull.INSTANCE);else o.addProperty("hash",hex(v.hash)); o.addProperty("size",v.size);o.addProperty("modifiedAt",v.modifiedAt);o.addProperty("file",v.file);
                if(v.inline==null)o.add("inline",JsonNull.INSTANCE);else o.addProperty("inline",Base64.getEncoder().encodeToString(v.inline)); versions.add(o);
            } e.add("versions",versions); entries.add(e);
        } root.add("entries",entries);
        JsonArray packages=new JsonArray();for(WebDavJsonMaster.PackageInfo p:master.packages.values()){JsonObject o=new JsonObject();o.addProperty("id",p.id);o.addProperty("module",p.module.id());o.addProperty("hash",hex(p.hash));o.addProperty("size",p.size);JsonArray a=new JsonArray();for(String member:p.members)a.add(member);o.add("members",a);packages.add(o);}root.add("packages",packages);
        JsonArray retired=new JsonArray();for(Map.Entry<String,Long> r:master.retired.entrySet()){JsonObject o=new JsonObject();o.addProperty("id",r.getKey());o.addProperty("retiredAt",r.getValue());retired.add(o);}root.add("retired",retired);
        JsonArray deletes=new JsonArray();for(WebDavJsonMaster.HistoryDeletion d:master.historyDeletes.values()){JsonObject o=new JsonObject();o.addProperty("id",d.id);o.addProperty("sourceId",d.sourceId);o.addProperty("configType",d.configType);o.addProperty("scope",d.scope);o.addProperty("historyKey",d.historyKey);o.addProperty("siteKey",d.siteKey);o.addProperty("vodId",d.vodId);o.addProperty("deletedAt",d.deletedAt);deletes.add(o);}root.add("historyDeletes",deletes);
        byte[] bytes=GSON.toJson(root).getBytes(StandardCharsets.UTF_8); if(bytes.length>WebDavTransport.MAX_MANIFEST)throw WebDavProtocolState.invalid(); return bytes;
    }

    static WebDavJsonMaster decode(byte[] bytes, WebDavCrypto.Check check) throws IOException {
        if(bytes==null||bytes.length>WebDavTransport.MAX_MANIFEST)throw WebDavProtocolState.invalid(); check.run();
        JsonElement parsed;
        try(JsonReader reader=new JsonReader(new InputStreamReader(new ByteArrayInputStream(bytes),StandardCharsets.UTF_8))){reader.setLenient(false);parsed=readValue(reader,0,new ParseBudget(),check);if(reader.peek()!=JsonToken.END_DOCUMENT)throw WebDavProtocolState.invalid();}
        catch(IllegalStateException|NumberFormatException e){throw WebDavProtocolState.invalid();}
        JsonObject root=obj(parsed); exact(root,"format","version","generation","entries","packages","retired","historyDeletes");
        if(!FORMAT.equals(str(root,"format"))||integer(root,"version")!=1)throw WebDavProtocolState.invalid();
        WebDavProtocolState state=new WebDavProtocolState();state.generation=positiveLong(root,"generation"); int inlineTotal=0; Set<String> versionIds=new HashSet<>();
        for(JsonElement ee:arr(root,"entries")) { check.run();JsonObject e=obj(ee);exact(e,"key","module","versions");String key=str(e,"key");WebDavModule module=module(str(e,"module"));if(!WebDavProtocolState.validKey(key)||!WebDavModule.canonical(key,module))throw WebDavProtocolState.invalid();List<WebDavProtocolState.Version> vs=new ArrayList<>();
            for(JsonElement ve:arr(e,"versions")){check.run();JsonObject v=obj(ve);exact(v,"id","clock","object","hash","size","modifiedAt","file","inline");String id=str(v,"id");if(!WebDavProtocolState.isId(id)||!versionIds.add(id))throw WebDavProtocolState.invalid();SortedMap<String,Long> clock=new TreeMap<>();JsonObject co=obj(v.get("clock"));for(Map.Entry<String,JsonElement> c:co.entrySet()){if(!WebDavProtocolState.isId(c.getKey()))throw WebDavProtocolState.invalid();long count=positiveLong(c.getValue());clock.put(c.getKey(),count);}if(clock.isEmpty()||clock.size()>WebDavProtocolState.MAX_ACTORS)throw WebDavProtocolState.invalid();
                String object=nullableString(v.get("object")),hashText=nullableString(v.get("hash")),inlineText=nullableString(v.get("inline"));boolean file=bool(v,"file");long size=nonnegativeLong(v,"size"),modified=nonnegativeLong(v,"modifiedAt");byte[] hash=hashText==null?null:unhex(hashText),inline=null;
                if(object==null){if(hash!=null||size!=0||file||inlineText!=null)throw WebDavProtocolState.invalid();}else{if(!WebDavProtocolState.isId(object)||hash==null||size>(file?WebDavProtocolState.MAX_FILE:WebDavProtocolState.MAX_DATA))throw WebDavProtocolState.invalid();if(inlineText!=null){try{inline=Base64.getDecoder().decode(inlineText);}catch(IllegalArgumentException x){throw WebDavProtocolState.invalid();}if(file||size!=inline.length||inline.length>WebDavProtocolState.MAX_INLINE||!java.security.MessageDigest.isEqual(hash,sha(inline)))throw WebDavProtocolState.invalid();inlineTotal=WebDavProtocolState.bound(inlineTotal+inline.length,WebDavProtocolState.MAX_INLINE_TOTAL,"inline data");}}
                vs.add(new WebDavProtocolState.Version(id,clock,object,hash,size,modified,file,inline));}
            if(vs.isEmpty()||vs.size()>WebDavProtocolState.MAX_VARIANTS||module.recordLike()&&vs.size()!=1||state.entries.put(key,new WebDavProtocolState.Entry(module,vs))!=null)throw WebDavProtocolState.invalid();
        }
        WebDavProtocolState.bound(state.entries.size(),WebDavProtocolState.MAX_ITEMS,"index entries");SortedMap<String,WebDavJsonMaster.PackageInfo> packages=new TreeMap<>();
        for(JsonElement pe:arr(root,"packages")){JsonObject p=obj(pe);exact(p,"id","module","hash","size","members");String id=str(p,"id");if(!WebDavProtocolState.isId(id))throw WebDavProtocolState.invalid();SortedSet<String> members=new TreeSet<>();for(JsonElement m:arr(p,"members")){String member=primitiveString(m);if(!WebDavProtocolState.isId(member)||!members.add(member))throw WebDavProtocolState.invalid();}WebDavJsonMaster.PackageInfo d=new WebDavJsonMaster.PackageInfo(id,module(str(p,"module")),unhex(str(p,"hash")),nonnegativeLong(p,"size"),members);if(packages.put(id,d)!=null)throw WebDavProtocolState.invalid();}
        SortedMap<String,Long> retired=new TreeMap<>();for(JsonElement re:arr(root,"retired")){JsonObject r=obj(re);exact(r,"id","retiredAt");String id=str(r,"id");if(!WebDavProtocolState.isId(id)||retired.put(id,positiveLong(r,"retiredAt"))!=null)throw WebDavProtocolState.invalid();}
        SortedMap<String,WebDavJsonMaster.HistoryDeletion> deletes=new TreeMap<>();for(JsonElement de:arr(root,"historyDeletes")){JsonObject d=obj(de);exact(d,"id","sourceId","configType","scope","historyKey","siteKey","vodId","deletedAt");String id=str(d,"id");WebDavJsonMaster.HistoryDeletion event=new WebDavJsonMaster.HistoryDeletion(id,str(d,"sourceId"),integer(d,"configType"),str(d,"scope"),str(d,"historyKey"),str(d,"siteKey"),str(d,"vodId"),positiveLong(d,"deletedAt"));if(!WebDavProtocolState.isId(id)||deletes.put(id,event)!=null)throw WebDavProtocolState.invalid();}
        WebDavJsonMaster result=new WebDavJsonMaster(state,packages,retired,deletes);WebDavJsonMaster.validate(result);check.run();return result;
    }
    private static JsonElement readValue(JsonReader reader, int depth, ParseBudget budget, WebDavCrypto.Check check) throws IOException {
        if (depth > MAX_JSON_DEPTH) throw new IOException("JSON nesting limit exceeded");
        if (++budget.nodes > MAX_JSON_NODES) throw new IOException("JSON node limit exceeded");
        if ((budget.nodes & (CHECK_INTERVAL - 1)) == 0) check.run();
        switch (reader.peek()) {
            case BEGIN_OBJECT: {
                JsonObject object = new JsonObject();
                reader.beginObject();
                while (reader.hasNext()) {
                    String name = reader.nextName();
                    if (object.has(name)) throw WebDavProtocolState.invalid();
                    object.add(name, readValue(reader, depth + 1, budget, check));
                }
                reader.endObject();
                return object;
            }
            case BEGIN_ARRAY: {
                JsonArray array = new JsonArray();
                reader.beginArray();
                while (reader.hasNext()) array.add(readValue(reader, depth + 1, budget, check));
                reader.endArray();
                return array;
            }
            case STRING: return new JsonPrimitive(reader.nextString());
            case NUMBER: return new JsonPrimitive(new BigDecimal(reader.nextString()));
            case BOOLEAN: return new JsonPrimitive(reader.nextBoolean());
            case NULL: reader.nextNull(); return JsonNull.INSTANCE;
            default: throw WebDavProtocolState.invalid();
        }
    }
    private static void exact(JsonObject o,String...keys)throws IOException {if(o.size()!=keys.length)throw WebDavProtocolState.invalid();for(String k:keys)if(!o.has(k))throw WebDavProtocolState.invalid();}
    private static JsonObject obj(JsonElement e)throws IOException {if(e==null||!e.isJsonObject())throw WebDavProtocolState.invalid();return e.getAsJsonObject();}
    private static JsonArray arr(JsonObject o,String k)throws IOException {JsonElement e=o.get(k);if(e==null||!e.isJsonArray())throw WebDavProtocolState.invalid();return e.getAsJsonArray();}
    private static String str(JsonObject o,String k)throws IOException{return primitiveString(o.get(k));}
    private static String primitiveString(JsonElement e)throws IOException {if(e==null||!e.isJsonPrimitive()||!e.getAsJsonPrimitive().isString())throw WebDavProtocolState.invalid();return e.getAsString();}
    private static String nullableString(JsonElement e)throws IOException{return e==null||e.isJsonNull()?null:primitiveString(e);}
    private static boolean bool(JsonObject o,String k)throws IOException {JsonElement e=o.get(k);if(e==null||!e.isJsonPrimitive()||!e.getAsJsonPrimitive().isBoolean())throw WebDavProtocolState.invalid();return e.getAsBoolean();}
    private static long nonnegativeLong(JsonObject o,String k)throws IOException {long n=number(o.get(k));if(n<0)throw WebDavProtocolState.invalid();return n;}
    private static long positiveLong(JsonObject o,String k)throws IOException {long n=number(o.get(k));if(n<=0)throw WebDavProtocolState.invalid();return n;}
    private static long positiveLong(JsonElement e)throws IOException {long n=number(e);if(n<=0)throw WebDavProtocolState.invalid();return n;}
    private static int integer(JsonObject o,String k)throws IOException {long n=number(o.get(k));if(n<Integer.MIN_VALUE||n>Integer.MAX_VALUE)throw WebDavProtocolState.invalid();return (int)n;}
    private static long number(JsonElement e)throws IOException {if(e==null||!e.isJsonPrimitive()||!e.getAsJsonPrimitive().isNumber())throw WebDavProtocolState.invalid();try{return new BigDecimal(e.getAsString()).longValueExact();}catch(Exception x){throw WebDavProtocolState.invalid();}}
    private static WebDavModule module(String s)throws IOException {for(WebDavModule m:WebDavModule.values())if(m.id().equals(s))return m;throw WebDavProtocolState.invalid();}
    private static byte[] unhex(String s)throws IOException {if(s==null||s.length()!=64)throw WebDavProtocolState.invalid();byte[] out=new byte[32];for(int i=0;i<32;i++){int a=Character.digit(s.charAt(i*2),16),b=Character.digit(s.charAt(i*2+1),16);if(a<0||b<0||Character.toLowerCase(s.charAt(i*2))!=s.charAt(i*2)||Character.toLowerCase(s.charAt(i*2+1))!=s.charAt(i*2+1))throw WebDavProtocolState.invalid();out[i]=(byte)(a*16+b);}return out;}
    private static String hex(byte[] b){StringBuilder s=new StringBuilder(64);for(byte v:b)s.append(String.format(Locale.ROOT,"%02x",v&255));return s.toString();}
    private static byte[] sha(byte[] b)throws IOException{try{return java.security.MessageDigest.getInstance("SHA-256").digest(b);}catch(Exception e){throw new IOException(e);}}
}
