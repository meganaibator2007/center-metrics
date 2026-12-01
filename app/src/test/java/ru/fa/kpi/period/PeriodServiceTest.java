package ru.fa.kpi.period;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import ru.fa.kpi.common.ConflictException;
import ru.fa.kpi.common.FieldValidationException;
import ru.fa.kpi.common.NotFoundException;

/**
 * Правила отчётных периодов (ФР-09, ТЗ 4.3): даты, пересечение периодов одного типа,
 * закрытие и переоткрытие, выбор текущего периода. База заменена заглушкой.
 */
@ExtendWith(MockitoExtension.class)
class PeriodServiceTest {

    private static final LocalDate NOV_1 = LocalDate.of(2026, 11, 1);
    private static final LocalDate NOV_30 = LocalDate.of(2026, 11, 30);

    @Mock
    private PeriodRepository periods;

    @Mock
    private ApplicationEventPublisher events;

    @InjectMocks
    private PeriodService service;

    private static Period period(long id, PeriodType type, LocalDate start, LocalDate end, PeriodStatus status) {
        Period period = new Period();
        period.setId(id);
        period.setName("Период " + id);
        period.setType(type);
        period.setStartDate(start);
        period.setEndDate(end);
        period.setStatus(status);
        return period;
    }

    @Test
    void createsPeriodAndTrimsName() {
        when(periods.save(any(Period.class))).thenAnswer(call -> {
            Period saved = call.getArgument(0);
            saved.setId(5L);
            return saved;
        });

        PeriodDto created = service.create(new PeriodRequest("  Ноябрь 2026  ", PeriodType.MONTH, NOV_1, NOV_30));

        assertThat(created.id()).isEqualTo(5L);
        assertThat(created.name()).isEqualTo("Ноябрь 2026");
        assertThat(created.closed()).isFalse();
    }

    @Test
    void oneDayPeriodIsAllowed() {
        when(periods.save(any(Period.class))).thenAnswer(call -> call.getArgument(0));

        PeriodDto created = service.create(new PeriodRequest("День науки", PeriodType.CUSTOM, NOV_1, NOV_1));

        assertThat(created.startDate()).isEqualTo(created.endDate());
    }

    @Test
    void endBeforeStartIsFieldError() {
        assertThatThrownBy(() -> service.create(new PeriodRequest("Ошибка", PeriodType.MONTH, NOV_30, NOV_1)))
                .isInstanceOfSatisfying(FieldValidationException.class, error ->
                        assertThat(error.getErrors()).containsEntry("endDate", "Окончание раньше начала"));
        verify(periods, never()).save(any());
    }

    @Test
    void overlappingPeriodOfSameTypeIsConflict() {
        when(periods.existsByTypeAndStartDateLessThanEqualAndEndDateGreaterThanEqual(
                PeriodType.MONTH, LocalDate.of(2026, 12, 31), NOV_30)).thenReturn(true);

        assertThatThrownBy(() -> service.create(
                new PeriodRequest("Пересечение", PeriodType.MONTH, NOV_30, LocalDate.of(2026, 12, 31))))
                .isInstanceOf(ConflictException.class);
        verify(periods, never()).save(any());
    }

    @Test
    void customPeriodsMayOverlap() {
        when(periods.save(any(Period.class))).thenAnswer(call -> call.getArgument(0));

        service.create(new PeriodRequest("Конкурс", PeriodType.CUSTOM, NOV_1, NOV_30));

        verify(periods, never()).existsByTypeAndStartDateLessThanEqualAndEndDateGreaterThanEqual(any(), any(), any());
    }

    @Test
    void closingPublishesEventForSnapshot() {
        Period open = period(1L, PeriodType.MONTH, NOV_1, NOV_30, PeriodStatus.OPEN);
        when(periods.findForUpdate(1L)).thenReturn(Optional.of(open));

        PeriodDto closed = service.close(1L, 9L);

        assertThat(closed.closed()).isTrue();
        assertThat(open.getClosedBy()).isEqualTo(9L);
        assertThat(open.getClosedAt()).isNotNull();
        verify(events).publishEvent(new PeriodClosed(1L, 9L));
    }

    @Test
    void closingTwiceIsConflict() {
        when(periods.findForUpdate(1L)).thenReturn(Optional.of(
                period(1L, PeriodType.MONTH, NOV_1, NOV_30, PeriodStatus.CLOSED)));

        assertThatThrownBy(() -> service.close(1L, 9L)).isInstanceOf(ConflictException.class);
        verifyNoInteractions(events);
    }

    @Test
    void reopenClearsClosingAndRejectsOpenPeriod() {
        Period closed = period(1L, PeriodType.MONTH, NOV_1, NOV_30, PeriodStatus.CLOSED);
        closed.setClosedBy(9L);
        when(periods.findForUpdate(1L)).thenReturn(Optional.of(closed));

        assertThat(service.reopen(1L, 2L, "Исправление ошибки в отчёте").closed()).isFalse();
        assertThat(closed.getClosedBy()).isNull();
        assertThatThrownBy(() -> service.reopen(1L, 2L, "Повторно")).isInstanceOf(ConflictException.class);
    }

    @Test
    void requireOpenRejectsClosedAndMissingPeriod() {
        when(periods.findForUpdate(1L)).thenReturn(Optional.of(
                period(1L, PeriodType.MONTH, NOV_1, NOV_30, PeriodStatus.CLOSED)));
        when(periods.findForUpdate(2L)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.requireOpen(1L)).isInstanceOf(ConflictException.class);
        assertThatThrownBy(() -> service.requireOpen(2L)).isInstanceOf(NotFoundException.class);
    }

    @Test
    void currentPicksLongestOpenPeriodContainingToday() {
        LocalDate today = LocalDate.now();
        Period month = period(1L, PeriodType.MONTH, today.withDayOfMonth(1), today.withDayOfMonth(today.lengthOfMonth()),
                PeriodStatus.OPEN);
        Period year = period(2L, PeriodType.YEAR, today.withDayOfYear(1), today.withDayOfYear(today.lengthOfYear()),
                PeriodStatus.OPEN);
        when(periods.findByStatus(PeriodStatus.OPEN)).thenReturn(List.of(month, year));

        assertThat(service.current().id()).isEqualTo(2L);
    }

    @Test
    void currentFallsBackToLatestOpenPeriodAndFailsWithoutOpen() {
        LocalDate today = LocalDate.now();
        Period past = period(1L, PeriodType.MONTH, today.minusMonths(3), today.minusMonths(2), PeriodStatus.OPEN);
        Period future = period(2L, PeriodType.MONTH, today.plusMonths(1), today.plusMonths(2), PeriodStatus.OPEN);
        when(periods.findByStatus(PeriodStatus.OPEN)).thenReturn(List.of(past, future), List.of());

        assertThat(service.current().id()).isEqualTo(2L);
        assertThatThrownBy(() -> service.current()).isInstanceOf(NotFoundException.class);
    }

    @Test
    void periodBoundariesAreInclusive() {
        Period month = period(1L, PeriodType.MONTH, NOV_1, NOV_30, PeriodStatus.OPEN);

        assertThat(month.contains(NOV_1)).isTrue();
        assertThat(month.contains(NOV_30)).isTrue();
        assertThat(month.contains(NOV_1.minusDays(1))).isFalse();
        assertThat(month.contains(NOV_30.plusDays(1))).isFalse();
    }
}
