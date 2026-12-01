package ru.fa.kpi.scoring;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import ru.fa.kpi.achievement.AchievementApproved;
import ru.fa.kpi.achievement.AchievementRejected;
import ru.fa.kpi.period.PeriodClosed;

/** Слушает события синхронно: начисление и решение по достижению сохраняются одной транзакцией. */
@Component
@RequiredArgsConstructor
@Slf4j
class ScoringEventListener {

    private final ScoringService scoring;

    @EventListener
    void on(AchievementApproved event) {
        scoring.accrue(event);
        log.info("Начисление по достижению {} (редакция {}): долей сотрудников {}, период {}",
                event.achievementId(), event.revision(), event.shares().size(), event.periodId());
    }

    @EventListener
    void on(AchievementRejected event) {
        scoring.cancel(event);
        log.info("Начисления по достижению {} отменены", event.achievementId());
    }

    @EventListener
    void on(PeriodClosed event) {
        scoring.snapshot(event);
        log.info("Снимок итогов периода {} сохранён", event.periodId());
    }
}
