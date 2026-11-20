package com.csinterview.common.pojo.user.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 更新当前用户信息请求（全字段可选，传 null 不更新）
 */
@Data
public class UpdateMeDTO {

    @Size(max = 32)
    private String nickname;

    @Email
    @Size(max = 128)
    private String email;

    @Size(max = 512)
    private String avatar;
}
