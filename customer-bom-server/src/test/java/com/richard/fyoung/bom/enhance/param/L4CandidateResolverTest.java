package com.richard.fyoung.bom.enhance.param;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class L4CandidateResolverTest {

    @Test
    void extractDesignatorPrefix_R1() {
        assertEquals("R", L4CandidateResolver.extractDesignatorPrefix("R1"));
    }

    @Test
    void extractDesignatorPrefix_C10() {
        assertEquals("C", L4CandidateResolver.extractDesignatorPrefix("C10"));
    }

    @Test
    void extractDesignatorPrefix_LED3() {
        assertEquals("LED", L4CandidateResolver.extractDesignatorPrefix("LED3"));
    }

    @Test
    void extractDesignatorPrefix_U5() {
        assertEquals("U", L4CandidateResolver.extractDesignatorPrefix("U5"));
    }

    @Test
    void extractDesignatorPrefix_null() {
        assertNull(L4CandidateResolver.extractDesignatorPrefix(null));
    }

    @Test
    void extractDesignatorPrefix_empty() {
        assertNull(L4CandidateResolver.extractDesignatorPrefix(""));
    }

    @Test
    void extractDesignatorPrefix_numbersOnly() {
        assertNull(L4CandidateResolver.extractDesignatorPrefix("123"));
    }
}
