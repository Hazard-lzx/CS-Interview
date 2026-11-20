package com.csinterview.user.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.csinterview.common.pojo.user.entity.KeyUsageStat;
import org.apache.ibatis.annotations.Insert;

public interface KeyUsageStatMapper extends BaseMapper<KeyUsageStat> {

    /**
     * 日粒度用量累加（同 key 同日唯一约束，命中则累加）
     */
    @Insert("""
            INSERT INTO key_usage_stat(user_id, key_id, stat_date, call_count, token_in, token_out)
            VALUES(#{userId}, #{keyId}, #{statDate}, #{callCount}, #{tokenIn}, #{tokenOut})
            ON DUPLICATE KEY UPDATE
                call_count = call_count + VALUES(call_count),
                token_in = token_in + VALUES(token_in),
                token_out = token_out + VALUES(token_out)
            """)
    int upsertDaily(KeyUsageStat stat);
}
