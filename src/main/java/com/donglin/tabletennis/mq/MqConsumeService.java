package com.donglin.tabletennis.mq;

import com.donglin.tabletennis.mq.entity.MqConsumeRecord;
import com.donglin.tabletennis.mq.mapper.MqConsumeRecordMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

/**
 * 本地消费幂等表抢占服务（利用 uk_group_bizkey 唯一索引防重复消费及对账延迟消息冲突）。
 *
 * @author donglin
 */
@Service
@RequiredArgsConstructor
public class MqConsumeService {

    private final MqConsumeRecordMapper consumeRecordMapper;

    /**
     * 尝试抢占某条消息的处理权力。
     *
     * @return true=抢占成功（首次处理）, false=已被消费或已被对账任务拦截
 *
 * @author donglin
     */
    public boolean tryClaim(String consumerGroup, String businessKey, String topic, String consumeStatus) {
        MqConsumeRecord record = new MqConsumeRecord();
        record.setConsumerGroup(consumerGroup);
        record.setBusinessKey(businessKey);
        record.setTopic(topic);
        record.setConsumeStatus(consumeStatus);
        try {
            consumeRecordMapper.insert(record);
            return true;
        } catch (DuplicateKeyException ex) {
            return false;
        }
    }
}
