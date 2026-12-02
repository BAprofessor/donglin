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
 * 超长延迟二级投递任务：
 * 针对提前 3~7 天发起的约球局，当距开赛进入 26 小时窗口时补发“开赛前2小时流局”RocketMQ 定时消息。
 *
 * @author donglin
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class MatchAbortDispatchTask {

    private static final long FIXED_DELAY_MS = 300_000L;
    private static final long INITIAL_DELAY_MS = 45_000L;
    private static final long DISPATCH_HORIZON_HOURS = 26L;
    private static final long ABORT_BEFORE_START_HOURS = 2L;
    private static final long MIN_DELIVER_DELAY_MS = 1_000L;

    private final MatchPlayRoomMapper roomMapper;
    private final MqProducerService mqProducerService;

    @Scheduled(fixedDelay = FIXED_DELAY_MS, initialDelay = INITIAL_DELAY_MS)
    public void dispatchPendingMatchAbortMessages() {
        LocalDateTime horizon = LocalDateTime.now().plusHours(DISPATCH_HORIZON_HOURS);
        List<MatchPlayRoom> rooms = roomMapper.selectList(
                new LambdaQueryWrapper<MatchPlayRoom>()
                        .eq(MatchPlayRoom::getStatus, MatchPlayRoom.STATUS_MATCHING)
                        .eq(MatchPlayRoom::getAbortMsgSent, 0)
                        .le(MatchPlayRoom::getStartTime, horizon));
        if (rooms.isEmpty()) {
            return;
        }

        int dispatched = 0;
        for (MatchPlayRoom room : rooms) {
            try {
                long deliverAt = Math.max(
                        System.currentTimeMillis() + MIN_DELIVER_DELAY_MS,
                        room.getStartTime().minusHours(ABORT_BEFORE_START_HOURS)
                                .atZone(ZoneId.systemDefault()).toInstant().toEpochMilli());
                mqProducerService.sendMatchAbortDelay(
                        new MatchAbortMessage(room.getId(), room.getVersion()), deliverAt);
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
