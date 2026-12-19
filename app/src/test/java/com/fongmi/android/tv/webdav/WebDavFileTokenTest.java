package com.fongmi.android.tv.webdav;

import android.content.Context;
import android.content.SharedPreferences;
import com.fongmi.android.tv.App;
import com.fongmi.android.tv.gitcloud.secure.GitCloudTokenStore;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import java.io.File;
import java.io.IOException;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=28, application=WebDavFileTokenTest.TestApp.class)
public class WebDavFileTokenTest {
    public static class TestApp extends App {
        boolean failCommit;
        @Override public void onCreate() {}
        @Override public SharedPreferences getSharedPreferences(String name,int mode) {
            SharedPreferences actual=super.getSharedPreferences(name,mode);
            if(!failCommit)return actual;
            return (SharedPreferences)Proxy.newProxyInstance(getClassLoader(),new Class[]{SharedPreferences.class},(proxy,method,args)->{
                if(method.getName().equals("edit")) {
                    SharedPreferences.Editor editor=actual.edit();
                    return Proxy.newProxyInstance(getClassLoader(),new Class[]{SharedPreferences.Editor.class},(p,m,a)->m.getName().equals("commit")?false:m.invoke(editor,a));
                }
                return method.invoke(actual,args);
            });
        }
    }
    private TestApp app;
    @Before public void setup()throws Exception{
        app=(TestApp)RuntimeEnvironment.getApplication();java.lang.reflect.Field f=App.class.getDeclaredField("instance");f.setAccessible(true);f.set(null,app);app.getSharedPreferences("git_cloud_tokens",Context.MODE_PRIVATE).edit().clear().commit();
    }
    @Test public void strictDecryptAndLocalReencryptRoundTrip()throws Exception{
        assertTrue(GitCloudTokenStore.applyTokenStrict("account",null,"first"));assertEquals("first",GitCloudTokenStore.exportTokensStrict().get("account").getAsString());
        assertTrue(GitCloudTokenStore.applyTokenStrict("account","first","second"));assertEquals("second",GitCloudTokenStore.exportTokensStrict().get("account").getAsString());
        assertFalse(GitCloudTokenStore.applyTokenStrict("account","first","wrong"));assertTrue(GitCloudTokenStore.applyTokenStrict("account","second",null));assertEquals(0,GitCloudTokenStore.exportTokensStrict().size());
    }
    @Test public void corruptCipherAndKeyAreExplicitErrors()throws Exception{
        app.getSharedPreferences("git_cloud_tokens",0).edit().putString("corrupt","local-v1:AA==").commit();assertTrue(assertThrows(IOException.class,()->GitCloudTokenStore.exportTokensStrict()).getMessage().contains("1 entries"));
        File key=new File(app.getNoBackupFilesDir(),"git_cloud_token.key");key.getParentFile().mkdirs();Files.write(key.toPath(),new byte[]{1});assertTrue(assertThrows(IOException.class,()->GitCloudTokenStore.applyTokenStrict("new",null,"value")).getMessage().contains("re-encryption"));
    }
    @Test public void failedCommitAndCancellationDoNotReportApplied()throws Exception{
        app.failCommit=true;assertTrue(assertThrows(IOException.class,()->GitCloudTokenStore.applyTokenStrict("account",null,"value")).getMessage().contains("commit"));app.failCommit=false;
        assertThrows(java.io.InterruptedIOException.class,()->GitCloudTokenStore.applyTokenStrict("account",null,"value",()->false));assertEquals(0,GitCloudTokenStore.exportTokensStrict().size());
    }
}
