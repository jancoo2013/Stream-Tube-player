// SPDX-License-Identifier: GPL-3.0-or-later
package com.jancoo2013.extractorlab;

import org.junit.Test;
import java.io.IOException;
import static org.junit.Assert.*;

public class LabDiagnosticsTest {
    private static void rejected(LabDiagnostics d, long now, String code) {
        try { d.before(now); fail("expected rejection"); }
        catch (IOException ex) { assertEquals(code, ex.getMessage()); }
    }
    @Test public void requestLimit() throws Exception {
        LabDiagnostics d = new LabDiagnostics(0);
        for (int i=0;i<LabDiagnostics.MAX_REQUESTS;i++) { d.before(i); d.response(200); }
        rejected(d,100,"REQUEST_LIMIT");
        assertTrue(d.report(100).contains("20 / 20"));
    }
    @Test public void deadline() throws Exception {
        LabDiagnostics d = new LabDiagnostics(0);
        rejected(d,LabDiagnostics.MAX_NANOS,"DEADLINE");
    }
    @Test public void refusalStopsEntireOperation() throws Exception {
        for (int status : new int[]{401,403,429,302}) {
            LabDiagnostics d=new LabDiagnostics(0);
            d.before(1);
            String code=status==302?"REDIRECT":"HTTP_"+status;
            try { d.response(status); fail("expected refusal"); }
            catch (IOException e) { assertEquals(code,e.getMessage()); }
            rejected(d,2,code);
            assertTrue(d.report(2).contains(code));
        }
    }
    @Test public void separateOperationsAndSafeReport() throws Exception {
        LabDiagnostics a=new LabDiagnostics(0), b=new LabDiagnostics(0);
        a.before(1); a.stop("CANCELLED"); rejected(a,2,"CANCELLED");
        b.before(1); b.response(200);
        assertTrue(b.report(2).contains("HTTP: 200"));
        assertFalse(b.report(2).contains("CANCELLED"));
    }
}
