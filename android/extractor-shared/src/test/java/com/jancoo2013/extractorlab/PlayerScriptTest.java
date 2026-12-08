package com.jancoo2013.extractorlab;

import org.junit.Test;
import static org.junit.Assert.*;

public class PlayerScriptTest {
    @Test public void normalPlayerFunctionGetsStringArguments() {
        assertEquals("cba", PlayerScript.run("function f(s){return s.split('').reverse().join('')}", "f", "abc"));
    }
    @Test public void exposesOnlySafeGlobals() {
        assertEquals("undefined:undefined", PlayerScript.run("function f(){return typeof Packages+':'+typeof java}", "f"));
    }
    @Test public void displayTextIsBoundedBeforeStorageOrSessionMetadata() {
        var hit = new LabProvider.Hit("abcdefghijk", "x".repeat(1025), "y".repeat(513), null, 1, 0, null, null, null);
        assertEquals(1024, hit.title().length());
        assertEquals(512, hit.channel().length());
    }
}
