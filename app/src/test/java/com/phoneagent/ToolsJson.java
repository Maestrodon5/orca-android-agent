package com.phoneagent;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import java.io.File;
import java.nio.file.Files;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class ToolsJson {
    @Test public void write() throws Exception {
        File out = new File(System.getProperty("user.dir"), "../desktop/orca-extension/server/tools.json");
        Files.write(out.toPath(), Tools.mcp().toString(2).getBytes("UTF-8"));
    }
}
