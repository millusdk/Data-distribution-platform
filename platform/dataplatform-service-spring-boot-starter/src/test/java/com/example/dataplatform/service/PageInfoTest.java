package com.example.dataplatform.service;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class PageInfoTest {

    @Test
    void computesTotalPages() {
        assertThat(PageInfo.of(0, 20, 45, true, true, null, null).totalPages()).isEqualTo(3);
        assertThat(PageInfo.of(2, 20, 40, true, false, null, null).totalPages()).isEqualTo(2);
        assertThat(PageInfo.of(0, 20, 0, true, false, null, null).totalPages()).isZero();
        assertThat(PageInfo.of(null, 0, 45, true, false, null, null).totalPages()).isZero();
    }
}
