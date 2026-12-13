package org.dualremote.agent;

interface IShortcutLauncher {
    boolean launch(String component) = 0;
    void destroy() = 16777114;
}
