package com.fongmi.android.tv.player.danmaku;

import static org.junit.Assert.*;
import com.chaquo.python.PyObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.util.ReflectionHelpers;
import java.lang.reflect.Proxy;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=28, shadows=SpiderDanmakuLifetimeTest.PythonCalls.class)
public class SpiderDanmakuLifetimeTest {
    static final AtomicInteger pythonStops = new AtomicInteger();
    static CountDownLatch pythonEntered;
    static CountDownLatch pythonRelease;
    static PyObject pythonStop;

    @Test public void pythonDestroyDetachesAndClosesActiveAndLateHandlesOnce() throws Exception {
        var ctor=PyObject.class.getDeclaredConstructor(long.class); ctor.setAccessible(true);
        PyObject app=ctor.newInstance(0L); pythonStop=ctor.newInstance(0L);
        pythonStops.set(0); pythonEntered=null; pythonRelease=null;
        var spider=new com.fongmi.chaquo.Spider(app,app,"fixture");
        AutoCloseable handle=spider.danmaku("room", item -> {});
        spider.destroy(); handle.close(); spider.destroy();
        assertEquals(1,pythonStops.get());
        try { spider.danmaku("room", item -> {}); fail("start after destroy"); } catch(IllegalStateException expected) {}
        pythonEntered=new CountDownLatch(1); pythonRelease=new CountDownLatch(1);
        var lateSpider=new com.fongmi.chaquo.Spider(app,app,"fixture");
        ExecutorService executor=Executors.newSingleThreadExecutor();
        try {
            Future<AutoCloseable> start=executor.submit(() -> lateSpider.danmaku("room", item -> {}));
            assertTrue(pythonEntered.await(5,TimeUnit.SECONDS));
            long beforeDestroy = System.nanoTime();
            lateSpider.destroy();
            assertTrue("destroy must not block on a Python plugin", System.nanoTime() - beforeDestroy < TimeUnit.SECONDS.toNanos(1));
            pythonRelease.countDown();
            start.get(2,TimeUnit.SECONDS).close();
            assertEquals(2,pythonStops.get());
        } finally { pythonRelease.countDown(); executor.shutdownNow(); }
    }

    @Implements(value=PyObject.class, isInAndroidSdk=false)
    public static class PythonCalls {
        @Implementation public PyObject callAttr(String name, Object... args) {
            if (name.equals("danmaku")) {
                CountDownLatch entered=pythonEntered, release=pythonRelease;
                if (entered!=null) { entered.countDown(); try { assertTrue(release.await(8,TimeUnit.SECONDS)); } catch(InterruptedException e) { throw new RuntimeException(e); } }
                return pythonStop;
            }
            return null;
        }
        @Implementation public PyObject call(Object... args) { pythonStops.incrementAndGet(); return null; }
    }

    @Test public void quickJsDestroyUnblocksPendingPromiseAndNeverInvokesReleasedObject() throws Exception {
        Class<?> jsObjectType=Class.forName("com.whl.quickjs.wrapper.JSObject");
        Class<?> jsFunctionType=Class.forName("com.whl.quickjs.wrapper.JSFunction");
        CountDownLatch started=new CountDownLatch(1); AtomicBoolean released=new AtomicBoolean(); AtomicInteger deadAccess=new AtomicInteger();
        Object pending=object(jsObjectType,jsFunctionType,(name,args) -> function(jsFunctionType,a -> null));
        Object root=object(jsObjectType,jsFunctionType,(name,args) -> {
            if (released.get()) { deadAccess.incrementAndGet(); throw new AssertionError("released JSObject access"); }
            if (name.equals("startDanmaku")) return function(jsFunctionType,a -> { started.countDown(); return pending; });
            return null;
        }, () -> released.set(true));
        var spider=new com.fongmi.quickjs.crawler.Spider("fixture",null); ReflectionHelpers.setField(spider,"jsObject",root);
        ExecutorService executor=Executors.newSingleThreadExecutor();
        try {
            Future<AutoCloseable> start=executor.submit(() -> spider.danmaku("room",item -> {}));
            assertTrue(started.await(2,TimeUnit.SECONDS));
            spider.destroy();
            try { start.get(2,TimeUnit.SECONDS); fail("pending start survived destroy"); } catch(ExecutionException expected) {}
            assertTrue(released.get()); assertEquals(0,deadAccess.get());
            assertNull(ReflectionHelpers.getField(spider,"jsObject"));
        } finally { spider.destroy(); executor.shutdownNow(); }
    }

    @Test public void quickJsDestroyWaitsForAsyncContinuationWithoutBlockingWorker() throws Exception {
        Class<?> jsObjectType = Class.forName("com.whl.quickjs.wrapper.JSObject");
        Class<?> jsFunctionType = Class.forName("com.whl.quickjs.wrapper.JSFunction");
        Class<?> callbackType = Class.forName("com.whl.quickjs.wrapper.JSCallFunction");
        AtomicBoolean callbackRan=new AtomicBoolean();
        AtomicBoolean nativeReleasedBeforeCallback=new AtomicBoolean();
        AtomicReference<Object> owner=new AtomicReference<>();
        Object thenFunction=function(jsFunctionType,args->{
            Object callback=args[0];
            java.util.concurrent.ThreadPoolExecutor worker=ReflectionHelpers.getField(owner.get(),"executor");
            worker.execute(()->{try{callbackType.getMethod("call",Object[].class).invoke(callback,(Object)new Object[]{"done"});callbackRan.set(true);}catch(Exception e){throw new RuntimeException(e);}});
            return null;
        });
        Object promise=object(jsObjectType,jsFunctionType,(name,args)->"then".equals(name)?thenFunction:null);
        Object root=object(jsObjectType,jsFunctionType,(name,args)->"destroy".equals(name)?function(jsFunctionType,values->promise):null,()->nativeReleasedBeforeCallback.set(!callbackRan.get()));
        Class<?> type=Class.forName("com.fongmi.quickjs.crawler.Spider");
        Object spider=type.getConstructor(String.class,Class.forName("dalvik.system.DexClassLoader")).newInstance("fixture",null);
        owner.set(spider); ReflectionHelpers.setField(spider,"jsObject",root);
        type.getMethod("destroy").invoke(spider);
        assertTrue("async destroy callback must drain on the free serialized executor",callbackRan.get());
        assertFalse("native QuickJS context released before async destroy callback",nativeReleasedBeforeCallback.get());
    }
    interface JsBody { Object call(String name,Object[] args); }
    static Object object(Class<?> jsObject,Class<?> jsFunction,JsBody body) { return object(jsObject,jsFunction,body,() -> {}); }
    static Object object(Class<?> jsObject,Class<?> jsFunction,JsBody body,Runnable release) {
        return Proxy.newProxyInstance(jsObject.getClassLoader(),new Class[]{jsObject},(proxy,method,args) -> {
            if (method.getName().equals("getJSFunction")) return body.call((String)args[0],args);
            if (method.getName().equals("release")) { release.run(); return null; }
            if (method.getReturnType()==boolean.class) return true;
            if (method.getReturnType()==int.class) return 0;
            if (method.getReturnType()==long.class) return 0L;
            return null;
        });
    }
    static Object function(Class<?> jsFunction,java.util.function.Function<Object[],Object> body) {
        return Proxy.newProxyInstance(jsFunction.getClassLoader(),new Class[]{jsFunction},(proxy,method,args) -> {
            if (method.getName().equals("call")) return body.apply((Object[])args[0]);
            if (method.getReturnType()==boolean.class) return true;
            if (method.getReturnType()==int.class) return 0;
            if (method.getReturnType()==long.class) return 0L;
            return null;
        });
    }
    @Test public void quickJsExecutorKeepsAnUnboundedSerializedCallbackQueue() throws Exception {
        Class<?> spiderType = Class.forName("com.fongmi.quickjs.crawler.Spider");
        Class<?> dexType = Class.forName("dalvik.system.DexClassLoader");
        Object spider = spiderType.getConstructor(String.class, dexType).newInstance("fixture", null);
        java.util.concurrent.ThreadPoolExecutor executor = ReflectionHelpers.getField(spider, "executor");
        CountDownLatch entered = new CountDownLatch(1); CountDownLatch release = new CountDownLatch(1);
        executor.execute(() -> { entered.countDown(); try { release.await(); } catch (InterruptedException e) { Thread.currentThread().interrupt(); } });
        assertTrue(entered.await(2, TimeUnit.SECONDS));
        for (int i = 0; i < 12; i++) executor.execute(() -> {});
        assertEquals(12, executor.getQueue().size());
        release.countDown();
        spiderType.getMethod("destroy").invoke(spider);
    }
    @Test public void quickJsAsyncDestroyContinuationRunsBeforeSerializedNativeRelease() throws Exception {
        Class<?> jsObjectType = Class.forName("com.whl.quickjs.wrapper.JSObject");
        Class<?> jsFunctionType = Class.forName("com.whl.quickjs.wrapper.JSFunction");
        Class<?> callbackType = Class.forName("com.whl.quickjs.wrapper.JSCallFunction");
        AtomicBoolean callbackCompleted = new AtomicBoolean();
        AtomicBoolean releasedBeforeCallback = new AtomicBoolean();
        AtomicReference<Object> spiderRef = new AtomicReference<>();
        Object thenFunction = function(jsFunctionType, values -> {
            Object callback = values[0];
            java.util.concurrent.Executor executor = ReflectionHelpers.getField(spiderRef.get(), "executor");
            executor.execute(() -> {
                try {
                    callbackType.getMethod("call", Object[].class).invoke(callback, (Object) new Object[]{"ok"});
                    callbackCompleted.set(true);
                } catch (Exception error) { throw new RuntimeException(error); }
            });
            return null;
        });
        Object promise = object(jsObjectType, jsFunctionType, (name, args) -> "then".equals(name) ? thenFunction : null);
        Object root = object(jsObjectType, jsFunctionType, (name, args) -> "destroy".equals(name) ? function(jsFunctionType, values -> promise) : null, () -> releasedBeforeCallback.set(!callbackCompleted.get()));
        Class<?> spiderType = Class.forName("com.fongmi.quickjs.crawler.Spider");
        Object spider = spiderType.getConstructor(String.class, Class.forName("dalvik.system.DexClassLoader")).newInstance("fixture", null);
        spiderRef.set(spider);
        ReflectionHelpers.setField(spider, "jsObject", root);
        spiderType.getMethod("destroy").invoke(spider);
        assertTrue("Promise continuation must execute on available JS callback worker", callbackCompleted.get());
        assertFalse("native JSObject released before JS destroy completed", releasedBeforeCallback.get());
    }
}