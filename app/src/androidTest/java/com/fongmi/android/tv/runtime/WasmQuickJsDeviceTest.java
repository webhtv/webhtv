package com.fongmi.android.tv.runtime;

import androidx.test.platform.app.InstrumentationRegistry;
import com.fongmi.quickjs.wasm.WasmBridge;
import com.whl.quickjs.wrapper.QuickJSContext;
import com.whl.quickjs.wrapper.JSObject;
import com.whl.quickjs.wrapper.JSArray;
import org.junit.Test;
import java.util.HashMap;
import java.util.Map;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.io.InputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;

public final class WasmQuickJsDeviceTest {
    @Test public void realQuickJsWasmAndLegacySpiderContracts() throws Exception {
        com.whl.quickjs.android.QuickJSLoader.init();
        var assets=InstrumentationRegistry.getInstrumentation().getTargetContext().getAssets();
        try (QuickJSContext ctx=QuickJSContext.create();
             WasmBridge owner=new WasmBridge(ctx,read(assets.open("js/lib/wasm.js")))) {
            ctx.evaluate(fixture());
            legacy(ctx,read(assets.open("js/lib/spider.js")));
            cleanup(ctx,owner);
        }
    }

    @Test public void actualSpiderPreservesWasmLegacyExportsAndProxyFormats() throws Exception {
        com.whl.quickjs.android.QuickJSLoader.init();
        var context=InstrumentationRegistry.getInstrumentation().getTargetContext();
        com.github.catvod.Init.set(context);
        String api="{init:()=>{globalThis.probe=wasm.instantiate(new Uint8Array([0,97,115,109,1,0,0,0,1,7,1,96,2,127,127,1,127,3,2,1,0,7,7,1,3,97,100,100,0,0,10,9,1,7,0,32,0,32,1,106,11]))},home:()=>String(probe.call('add',19,23)),proxy:p=>p.shape==='3'?[200,'text/plain','plain']:p.shape==='4'?[206,'text/plain','range',{'X-Test':'retained'}]:[200,'application/octet-stream','data:;base64,AAEC',{'X-Test':'retained'},1],destroy:()=>probe.close()}";
        for(int format=0;format<3;format++) {
            String content=format==0?"export default "+api:format==1?"export default ()=> ("+api+")":"export function __jsEvalReturn(){return "+api+"}";
            com.fongmi.quickjs.utils.Module module=new com.fongmi.quickjs.utils.Module() {
                @Override public String fetch(String name) { return content; }
            };
            com.fongmi.quickjs.crawler.Spider spider=new com.fongmi.quickjs.crawler.Spider("fixture-"+format+".js",null,module);
            spider.siteKey="wasm-runtime-fixture";
            try {
                spider.init(context,"");
                if(!"42".equals(spider.homeContent(false))) throw new AssertionError("Actual spider WASM failure format="+format);
                if(format<2) {
                    for(String shape:new String[]{"3","4","5"}) {
                        Object[] response=spider.proxy(Map.of("shape",shape));
                        try(InputStream body=(InputStream)response[2]; ByteArrayOutputStream output=new ByteArrayOutputStream()) {
                            byte[] buffer=new byte[1024]; int count;
                            while((count=body.read(buffer))!=-1) output.write(buffer,0,count);
                            byte[] data=output.toByteArray();
                            if(shape.equals("5") && !java.util.Arrays.equals(new byte[]{0,1,2},data)) throw new AssertionError("Base64 proxy bytes changed");
                            if(shape.equals("3") && !new String(data,StandardCharsets.UTF_8).equals("plain")) throw new AssertionError("Proxy3 body changed");
                            if(!shape.equals("3") && !"retained".equals(((Map<?,?>)response[3]).get("X-Test"))) throw new AssertionError("Proxy headers changed");
                        }
                    }
                }
            } finally { spider.destroy(); spider.destroy(); }
        }
    }

    public static void main(String[] args) throws Exception {
        System.load(args[0]);
        try (QuickJSContext ctx=QuickJSContext.create();
             WasmBridge owner=new WasmBridge(ctx,new String(Files.readAllBytes(Paths.get(args[1])),StandardCharsets.UTF_8))) {
            ctx.evaluate(new String(Files.readAllBytes(Paths.get(args[2])),StandardCharsets.UTF_8));
            if(args.length>3) legacy(ctx,new String(Files.readAllBytes(Paths.get(args[3])),StandardCharsets.UTF_8));
            cleanup(ctx,owner);
            System.out.println("WASM_QUICKJS_DEVICE_PASS");
        }
    }

    private static String read(InputStream input) throws Exception {
        try(input; ByteArrayOutputStream output=new ByteArrayOutputStream()) {
            byte[] buffer=new byte[8192]; int count;
            while((count=input.read(buffer))!=-1) output.write(buffer,0,count);
            return output.toString("UTF-8");
        }
    }

    private static String fixture() {
        return String.join("\n",
            "const check=(ok,msg)=>{if(!ok)throw new Error(msg)};const fail=(fn,text)=>{try{fn()}catch(e){check(String(e).includes(text),'Wrong error '+e);return}throw new Error('Missing failure '+text)};",
            "const add=new Uint8Array([0,97,115,109,1,0,0,0,1,7,1,96,2,127,127,1,127,3,2,1,0,7,7,1,3,97,100,100,0,0,10,9,1,7,0,32,0,32,1,106,11]);",
            "const imp=new Uint8Array([0,97,115,109,1,0,0,0,1,6,1,96,1,127,1,127,2,17,1,3,101,110,118,9,105,110,99,114,101,109,101,110,116,0,0,3,2,1,0,7,7,1,3,114,117,110,0,1,10,8,1,6,0,32,0,16,0,11]);",
            "const mem=new Uint8Array([0,97,115,109,1,0,0,0,5,4,1,1,1,2,7,10,1,6,109,101,109,111,114,121,2,0]);",
            "const spin=new Uint8Array([0,97,115,109,1,0,0,0,1,4,1,96,0,0,3,2,1,0,7,8,1,4,115,112,105,110,0,0,10,9,1,7,0,3,64,12,0,11,11]);",
            "const padded=new Uint8Array(add.length+2);padded.set(add,1);const one=wasm.instantiate(padded.subarray(1,1+add.length));check(one.call('add',19,23)===42,'arithmetic');one.close();fail(()=>one.call('add',19,23),'closed');",
            "const imported=wasm.instantiate(imp,{env:{increment:x=>x+1}});check(imported.call('run',41)===42,'host import');imported.close();const bad=wasm.instantiate(imp,{env:{increment:()=>{throw Error('sentinel')}}});fail(()=>bad.call('run',1),'sentinel');bad.close();",
            "const memory=wasm.instantiate(mem);memory.write(65532,new Uint8Array([7,8,9,10]));check([...memory.read(65532,4)].join(',')==='7,8,9,10','memory');check(memory.grow(1)===1&&memory.byteLength===131072,'grow');fail(()=>memory.read(131071,2),'out of bounds');memory.close();const fresh=wasm.instantiate(mem);check(fresh.read(0,1)[0]===0,'stale memory');fresh.close();",
            "fail(()=>wasm.instantiate(new Uint8Array([0,1,2])),'CompileError');if(typeof SharedArrayBuffer==='function'){fail(()=>wasm.instantiate(new Uint8Array(new SharedArrayBuffer(8))),'SharedArrayBuffer');fail(()=>wasm.instantiate(new DataView(new SharedArrayBuffer(8))),'SharedArrayBuffer');}const loop=wasm.instantiate(spin,{}, {timeoutMs:20});fail(()=>loop.call('spin'),'deadline');loop.close();globalThis.openForCleanup=wasm.instantiate(add);");
    }

    private static void cleanup(QuickJSContext ctx,WasmBridge owner) {
        owner.close(); owner.close();
        Object result=ctx.evaluate("(()=>{try{openForCleanup.call('add',19,23);return false}catch(error){return String(error).includes('closed')}})()");
        if(!Boolean.TRUE.equals(result)) throw new AssertionError("Context cleanup left WASM active");
    }

    private static void legacy(QuickJSContext ctx,String source) {
        Map<String,String> modules=new HashMap<>();
        String api="{home:()=> 'legacy-home',proxy:()=>[206,'text/plain','body',{X:'header'},1],danmaku:async(id,emit)=>{emit({text:id});return ()=>{globalThis.stopped++}}}";
        modules.put("legacy-object.js","export default " + api);
        modules.put("legacy-factory.js","export default () => (" + api + ")");
        modules.put("legacy-return.js","export function __jsEvalReturn(){return " + api + "}");
        ctx.setModuleLoader(new QuickJSContext.BytecodeModuleLoader() {
            @Override public String moduleNormalizeName(String base,String name) { return name; }
            @Override public byte[] getModuleBytecode(String name) {
                String content=modules.get(name);
                if(content==null) throw new IllegalArgumentException("Missing legacy fixture " + name);
                return ctx.compileModule(content,name);
            }
        });
        ctx.evaluate("globalThis.http=()=>{};globalThis.getDanmakuUrl=id=>'spider://site/'+id;globalThis.__emitDanmaku=(token,json)=>{globalThis.delivered=json};");
        for(String name:modules.keySet()) {
            ctx.evaluate("globalThis.__JS_SPIDER__=undefined;globalThis.stopped=0;globalThis.delivered=undefined;");
            ctx.evaluateModule(String.format(source,name),"adapter-"+name);
            if(!"legacy-home".equals(ctx.evaluate("__JS_SPIDER__.home()"))) throw new AssertionError("Legacy export format failed " + name);
            Object value=ctx.evaluate("__JS_SPIDER__.proxy()");
            if(!(value instanceof JSArray array)) throw new AssertionError("Legacy proxy did not return array");
            try {
                if(array.length()!=5 || !array.get(0).equals(206) || !array.get(4).equals(1)) throw new AssertionError("Legacy proxy shape changed");
            } finally { array.release(); }
            ctx.evaluate("__JS_SPIDER__.startDanmaku('room','token')");
            if(!"{\"text\":\"room\"}".equals(ctx.evaluate("delivered"))) throw new AssertionError("Legacy danmaku callback failed");
            ctx.evaluate("__JS_SPIDER__.destroy()");
            if(!Integer.valueOf(1).equals(ctx.evaluate("stopped"))) throw new AssertionError("Legacy danmaku was not stopped");
        }
        System.out.println("WASM_LEGACY_OBJECT_FACTORY_RETURN_PROXY_DANMAKU_PASS");
    }
}
