package com.kb.common.api;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.Data;

import java.io.Serializable;

@Data
public class PageQuery implements Serializable {

    @Min(value = 1, message = "pageNum min 1")
    private int pageNum = 1;

    @Min(value = 1, message = "pageSize min 1")
    @Max(value = 100, message = "pageSize max 100")
    private int pageSize = 20;

    private String keyword;

    public long offset() {
        return (long) (pageNum - 1) * pageSize;
    }
}
