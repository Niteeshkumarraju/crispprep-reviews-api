package com.crispprep.reviews.entity;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PaidDownloadTest {

    @Test
    void repeatDownloadsWithin24HoursAreFree() {
        PaidDownload d = new PaidDownload(1L, "book");
        assertTrue(d.add());            // first download uses one
        assertFalse(d.add());           // tapping again (save failed, second device) is free
        assertFalse(d.add());
        assertEquals(1, d.getCount());
        assertTrue(d.allowed(5));
    }

    @Test
    void atTheLimitOnlyTheGraceWindowIsOpen() {
        PaidDownload d = new PaidDownload(1L, "book");
        d.add();
        assertTrue(d.allowed(1));       // limit reached, but still inside 24 hours of the counted download
        d.reset();
        assertEquals(0, d.getCount());
        assertTrue(d.allowed(1));
        PaidDownload fresh = new PaidDownload(1L, "book");
        assertTrue(fresh.allowed(1));
        assertFalse(fresh.allowed(0));  // nothing counted yet and no downloads allowed
    }
}
