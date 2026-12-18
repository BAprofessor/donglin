package com.donglin.tabletennis.task;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.donglin.tabletennis.matchplay.entity.MatchPlayRoom;
import com.donglin.tabletennis.matchplay.mapper.MatchPlayRoomMapper;
import com.donglin.tabletennis.mq.MqProducerService;
import com.donglin.tabletennis.mq.message.MatchAbortMessage;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;

/**
 * 超长延迟二级投递任务：距开赛进入 26 小时窗口时补发“开赛前 2 小时流局”定时消息。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class MatchAbortDispatchTask {

    private final MatchPlayRoomMapper roomMapper;
    private final MqProducerService mqProducerService;

    @Scheduled(fixedDelay = 300_000L, initialDelay = 45_000L)
    public void dispatchPendingMatchAbortMessages() {
        List<MatchPlayRoom> rooms = roomMapper.selectList(new LambdaQueryWrapper<MatchPlayRoom>()
                .eq(MatchPlayRoom::getStatus, MatchPlayRoom.STATUS_MATCHING)
                .eq(MatchPlayRoom::getAbortMsgSent, 0)
                .le(MatchPlayRoom::getStartTime, LocalDateTime.now().plusHours(26L)));
        int dispatched = 0;
        for (MatchPlayRoom room : rooms) {
            try {
                long deliverAt = Math.max(
                        System.currentTimeMillis() + 1_000L,
                        room.getStartTime().minusHours(2L).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli());
                mqProducerService.sendMatchAbortDelay(new MatchAbortMessage(room.getId(), room.getVersion()), deliverAt);
                roomMapper.markAbortMsgSent(room.getId());
                dispatched++;
            } catch (Exception ex) {
                log.error("Failed to dispatch delayed MATCH_ABORT message: roomId={}", room.getId(), ex);
            }
        }
        if (dispatched > 0) {
            log.info("Dispatched delayed MATCH_ABORT messages for long-horizon rooms: count={}", dispatched);
        }
    }
}
