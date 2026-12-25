package com.kb.common.util;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RrfFusionTest {

    @Test
    void fusesTwoRankings() {
        List<RrfFusion.Fused> fused = RrfFusion.fuse(List.of(
                List.of("a", "b", "c"),
                List.of("b", "c", "a")
        ), 60, 3);
        assertEquals(3, fused.size());
        assertEquals("b", fused.get(0).id());
        assertTrue(fused.get(0).score() > fused.get(1).score());
    }

    @Test
    void singleListKeepsOrder() {
        List<RrfFusion.Fused> fused = RrfFusion.fuse(List.of(List.of("x", "y")), 60, 10);
        assertEquals("x", fused.get(0).id());
        assertEquals("y", fused.get(1).id());
    }
}
