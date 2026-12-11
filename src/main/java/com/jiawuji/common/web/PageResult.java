package com.jiawuji.common.web;

import java.util.List;

/** 统一分页体，page 从 1 起，size 默认 20、上限 100。 */
public record PageResult<T>(List<T> list, long total, int page, int size) {

    public static <T> PageResult<T> of(List<T> list, long total, int page, int size) {
        return new PageResult<>(list, total, page, size);
    }
}
