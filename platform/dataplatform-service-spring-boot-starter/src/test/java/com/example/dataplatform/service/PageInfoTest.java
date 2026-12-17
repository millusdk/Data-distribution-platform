package com.example.dataplatform.service;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class PageInfoTest {

    @Test
    void computesPages() {
        assertThat(PageInfo.of(0, 20, 45)).isEqualTo(new PageInfo(0, 20, 45, true, 3, true, null, null));
        assertThat(PageInfo.of(2, 20, 45)).isEqualTo(new PageInfo(2, 20, 45, true, 3, false, null, null));
        assertThat(PageInfo.of(0, 20, 0)).isEqualTo(new PageInfo(0, 20, 0, true, 0, false, null, null));
    }
}
