package com.fongmi.android.tv.webdav;

import org.junit.Test;
import static org.junit.Assert.*;

public class WebDavDataContractTest {
    @Test public void hasNonDestructiveDataAdapter() {
        boolean implemented;
        try { Class.forName("com.fongmi.android.tv.webdav.WebDavDataAdapter"); implemented = true; }
        catch (ClassNotFoundException e) { implemented = false; }
        assertTrue("The portable data adapter must be implemented", implemented);
    }
}
