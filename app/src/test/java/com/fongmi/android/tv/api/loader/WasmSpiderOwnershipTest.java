package com.fongmi.android.tv.api.loader;

import static org.junit.Assert.*;
import com.github.catvod.crawler.Spider;
import com.github.catvod.crawler.SpiderNull;
import com.github.catvod.wasm.WasmRuntime;
import org.junit.Test;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

public class WasmSpiderOwnershipTest {
    private static final byte[] ADD={0,97,115,109,1,0,0,0,1,7,1,96,2,127,127,1,127,3,2,1,0,7,7,1,3,97,100,100,0,0,10,9,1,7,0,32,0,32,1,106,11};
    static final class External extends Spider {
        final RuntimeException failure;
        External(RuntimeException failure) { this.failure=failure; }
        @Override public void destroy() { if (failure!=null) throw failure; }
    }
    private static WasmRuntime runtime(Spider spider) throws Exception {
        return (WasmRuntime) Spider.class.getMethod("wasm").invoke(spider);
    }
    private static WasmRuntime.Instance start(Spider spider) throws Exception {
        WasmRuntime runtime=runtime(spider);
        return runtime.instantiate(runtime.compile(ADD));
    }
    private static void closed(WasmRuntime.Instance instance) throws Exception {
        try { instance.call("add",19,23); fail("retired WASM call succeeded"); }
        catch (IllegalStateException expected) {}
    }
    @Test public void retiringOverrideWithoutSuperClosesOnlyItsOwnWasm() throws Exception {
        SpiderRegistry retired=new SpiderRegistry(), surviving=new SpiderRegistry();
        External old=new External(null), alive=new External(null);
        retired.get("old",()->old,s->{},e->{throw new AssertionError(e);});
        surviving.get("alive",()->alive,s->{},e->{throw new AssertionError(e);});
        WasmRuntime.Instance previous=start(old), current=start(alive);
        retired.clear();
        closed(previous);
        assertArrayEquals(new Object[]{42},current.call("add",19,23));
        try { runtime(old); fail("retirement recreated runtime"); }
        catch (java.lang.reflect.InvocationTargetException expected) { assertTrue(expected.getCause() instanceof IllegalStateException); }
        surviving.clear(); closed(current);
    }
    @Test public void thrownDestroyPreservesPrimaryAndStillClosesOtherInstances() throws Exception {
        SpiderRegistry registry=new SpiderRegistry();
        RuntimeException primary=new IllegalStateException("external destroy");
        External first=new External(primary), second=new External(null);
        registry.get("first",()->first,s->{},e->{});
        registry.get("second",()->second,s->{},e->{});
        WasmRuntime.Instance one=start(first), two=start(second);
        try { registry.clear(); fail("destroy error hidden"); } catch(RuntimeException expected) { assertSame(primary,expected); }
        closed(one); closed(two);
    }
    @Test public void failedInitClosesWasmWithoutReplacingOriginalFailure() throws Exception {
        RuntimeException primary=new IllegalArgumentException("init failed");
        RuntimeException cleanup=new IllegalStateException("destroy failed");
        External spider=new External(cleanup);
        WasmRuntime.Instance instance=start(spider);
        List<Throwable> failures=new ArrayList<>();
        assertNull(SpiderInit.create(()->spider,s->{throw primary;},failures::add,()->false));
        assertSame(primary,failures.get(0));
        assertSame(cleanup,primary.getSuppressed()[0]);
        closed(instance);
    }
    @Test public void lateFactoryResultCannotRetainWasmAfterRetirement() throws Exception {
        SpiderRegistry registry=new SpiderRegistry();
        External spider=new External(null);
        WasmRuntime.Instance instance=start(spider);
        CountDownLatch entered=new CountDownLatch(1), release=new CountDownLatch(1);
        var worker=Executors.newSingleThreadExecutor();
        try {
            var future=worker.submit(()->registry.get("late",()->{
                entered.countDown();
                boolean interrupted=false;
                for (;;) try { release.await(); break; } catch(InterruptedException error) { interrupted=true; }
                if(interrupted) Thread.currentThread().interrupt();
                return spider;
            },s->{},e->{}));
            assertTrue(entered.await(2,TimeUnit.SECONDS));
            registry.clear(); release.countDown();
            assertTrue(future.get(2,TimeUnit.SECONDS) instanceof SpiderNull);
        } finally { release.countDown(); worker.shutdownNow(); assertTrue(worker.awaitTermination(2,TimeUnit.SECONDS)); }
        closed(instance);
    }
}
