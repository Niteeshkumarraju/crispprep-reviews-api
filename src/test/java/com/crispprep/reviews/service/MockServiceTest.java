package com.crispprep.reviews.service;

import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class MockServiceTest {

    static byte[] json(String s) { return s.getBytes(StandardCharsets.UTF_8); }

    static final String OK = """
        {"id":"t-1","title":"Test","product":"book-1","minutes":10,"negative":0.3333333333,
         "questions":[{"q":"Q1","o":["a","b","c","d"],"a":2,"x":"why","t":"Sports"},
                      {"q":"Q2","o":["a","b"],"a":0},
                      {"q":"Q3","o":["w","x","y","z"],"a":3,"t":"Economy"}]}""";

    @Test
    void parsesAValidPaper() {
        MockService.Paper p = MockService.parse(json(OK));
        assertEquals("t-1", p.id());
        assertEquals(3, p.questions().size());
        assertEquals(2, p.questions().get(0).a());
        assertEquals("", p.questions().get(1).x());
    }

    @Test
    void rejectsBrokenPapersWithAClearMessage() {
        String[] bad = {
            "not json",
            OK.replace("\"t-1\"", "\"Bad Id!\""),
            OK.replace("\"minutes\":10", "\"minutes\":0"),
            OK.replace("\"negative\":0.3333333333", "\"negative\":2"),
            OK.replace("\"a\":2", "\"a\":4"),
            OK.replace("[\"a\",\"b\"]", "[\"a\",\"a\"]"),
            OK.replace("\"product\":\"book-1\",", ""),
        };
        for (String b : bad) assertThrows(ResponseStatusException.class, () -> MockService.parse(json(b)), b);
    }

    @Test
    void scoresWithNegativeMarking() {
        MockService.Paper p = MockService.parse(json(OK));
        MockService.Score s = MockService.score(p, new int[] { 2, 1, -1 });   // right, wrong, skipped
        assertEquals(1, s.right()); assertEquals(1, s.wrong()); assertEquals(1, s.skipped());
        assertEquals(667, s.scoreMilli());                                     // 1 - 1/3
        assertEquals(-1000, MockService.score(p, new int[] { 0, 1, 0 }).scoreMilli());   // three wrong
        assertEquals(3000, MockService.score(p, new int[] { 2, 0, 3 }).scoreMilli());
    }

    @Test
    void encodesAndDecodesAnswers() {
        MockService.Paper p = MockService.parse(json(OK));
        String s = MockService.encode(Arrays.asList(1, null, 3), p);
        assertEquals("1,-1,3", s);
        assertArrayEquals(new int[] { 1, -1, 3 }, MockService.decode(s, 3));
        assertArrayEquals(new int[] { -1, -1, -1 }, MockService.decode("", 3));
        assertThrows(ResponseStatusException.class, () -> MockService.encode(List.of(1, 1), p));        // wrong count
        assertThrows(ResponseStatusException.class, () -> MockService.encode(List.of(1, 2, 3), p));     // Q2 has 2 options
    }
}
