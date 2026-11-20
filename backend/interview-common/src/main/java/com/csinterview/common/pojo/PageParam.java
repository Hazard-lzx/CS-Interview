package com.csinterview.common.pojo;

import lombok.Data;

/**
 * 通用分页查询参数
 */
@Data
public class PageParam {

    private static final long DEFAULT_PAGE_NUM = 1;
    private static final long DEFAULT_PAGE_SIZE = 10;
    private static final long MAX_PAGE_SIZE = 100;

    private long pageNum = DEFAULT_PAGE_NUM;
    private long pageSize = DEFAULT_PAGE_SIZE;

    public long getOffset() {
        return (Math.max(pageNum, 1) - 1) * getEffectivePageSize();
    }

    public long getEffectivePageSize() {
        return Math.min(Math.max(pageSize, 1), MAX_PAGE_SIZE);
    }
}
