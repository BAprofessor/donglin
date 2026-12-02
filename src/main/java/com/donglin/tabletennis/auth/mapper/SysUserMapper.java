package com.donglin.tabletennis.auth.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.donglin.tabletennis.auth.entity.SysUser;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

import java.math.BigDecimal;

/**
 * 用户与积分信用 Mapper。
 *
 * @author donglin
 */
public interface SysUserMapper extends BaseMapper<SysUser> {

    @Update("UPDATE sys_user SET balance = balance - #{amount} WHERE id = #{userId} AND balance >= #{amount}")
    int deductBalance(@Param("userId") Long userId, @Param("amount") BigDecimal amount);

    @Update("UPDATE sys_user SET balance = balance + #{amount} WHERE id = #{userId}")
    int refundBalance(@Param("userId") Long userId, @Param("amount") BigDecimal amount);
}
