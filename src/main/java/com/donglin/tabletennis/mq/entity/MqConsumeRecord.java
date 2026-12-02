package com.donglin.tabletennis.mq.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * MQ 消息消费幂等与对账拦截记录实体。
 *
 * @author donglin
 */
@Data
@TableName("mq_consume_record")
public class MqConsumeRecord {

    public static final String STATUS_SUCCESS = "SUCCESS";
    public static final String STATUS_ABORTED_BY_RECONCILE = "ABORTED_BY_RECONCILE";

    @TableId(type = IdType.AUTO)
    private Long id;
    private String consumerGroup;
    private String businessKey;
    private String topic;
    private String consumeStatus;
    private LocalDateTime createTime;
}
