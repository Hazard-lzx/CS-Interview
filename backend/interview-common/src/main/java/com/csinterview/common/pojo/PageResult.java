package com.csinterview.common.pojo;

import lombok.Data;

import java.io.Serializable;
import java.util.List;

/**
 * 通用分页返回
 */
@Data
public class PageResult<T> implements Serializable {

    private static final long serialVersionUID = 1L;

    private long total;
    private List<T> records;

    public static <T> PageResult<T> of(long total, List<T> records) {
        PageResult<T> page = new PageResult<>();
        page.setTotal(total);
        page.setRecords(records);
        return page;
    }

    public static <T> PageResult<T> empty() {
        return of(0, List.of());
    }
}
