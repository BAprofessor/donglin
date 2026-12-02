package com.donglin.tabletennis.mq.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.donglin.tabletennis.mq.entity.MqConsumeRecord;

/**
 * MQ 消息消费幂等记录 Mapper。
 *
 * @author donglin
 */
public interface MqConsumeRecordMapper extends BaseMapper<MqConsumeRecord> {
}
