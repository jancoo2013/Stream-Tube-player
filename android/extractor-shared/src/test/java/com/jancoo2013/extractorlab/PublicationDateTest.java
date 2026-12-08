package com.jancoo2013.extractorlab;
import org.junit.Test;
import static org.junit.Assert.*;
import org.schabi.newpipe.extractor.localization.DateWrapper;
import java.time.Instant;
public class PublicationDateTest {
    @Test public void distinguishesPreciseAndApproximate() {
        Instant date = Instant.parse("2025-01-02T00:00:00Z");
        assertEquals("02.01.2025", LabProvider.displayDate(new DateWrapper(date), "last year"));
        assertEquals("2 days ago", LabProvider.displayDate(new DateWrapper(date,true),"2 days ago"));
        assertNull(LabProvider.displayDate(new DateWrapper(date,true),null));
        assertNull(LabProvider.displayDate(null," "));
    }
}
