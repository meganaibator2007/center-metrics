package ru.fa.kpi.indicator;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import ru.fa.kpi.common.Category;
import ru.fa.kpi.common.ConflictException;
import ru.fa.kpi.common.FieldValidationException;

/**
 * Справочник показателей (ФР-02, ТЗ 1.3): проверка типа оценки по категории, уникальность кода,
 * новая редакция при правке и выбор редакции по дате периода.
 */
@ExtendWith(MockitoExtension.class)
class IndicatorServiceTest {

    private static final LocalDate SEP_1 = LocalDate.of(2026, 9, 1);
    private static final LocalDate JAN_1 = LocalDate.of(2027, 1, 1);

    @Mock
    private IndicatorRepository indicators;

    @Mock
    private IndicatorVersionRepository versions;

    @InjectMocks
    private IndicatorService service;

    private static IndicatorRequest points(String code, Category category, BigDecimal basePoints, LocalDate validFrom) {
        return new IndicatorRequest(code, "Статья в журнале из перечня ВАК", category, EvaluationType.POINTS, "статья",
                basePoints, AccrualMethod.SHARED, AchievementType.PUBLICATION, null, null, null, BigDecimal.ONE,
                new BigDecimal("40"), null, false, "Ссылка на статью", null, true, true, validFrom);
    }

    private static IndicatorRequest target(String code, Category category) {
        return new IndicatorRequest(code, "Доля студентов в проектах", category, EvaluationType.TARGET, "%",
                null, null, null, new BigDecimal("50"), true, TargetDirection.AT_LEAST, null, null, null, false,
                null, null, true, false, SEP_1);
    }

    private Indicator existing() {
        Indicator indicator = new Indicator();
        indicator.setId(10L);
        indicator.setCode("ППС-01");
        indicator.setCategory(Category.PPS);
        IndicatorVersion first = new IndicatorVersion();
        first.setIndicator(indicator);
        first.setVersionNo(1);
        first.setValidFrom(SEP_1);
        IndicatorMapper.apply(first, points("ППС-01", Category.PPS, new BigDecimal("20"), SEP_1));
        indicator.getVersions().add(first);
        return indicator;
    }

    @Test
    void pointsIndicatorForPpsIsCreatedWithFirstVersion() {
        when(indicators.save(any(Indicator.class))).thenAnswer(call -> call.getArgument(0));

        IndicatorDto created = service.create(points("  ППС-01 ", Category.PPS, new BigDecimal("20"), SEP_1), 1L);

        assertThat(created.code()).isEqualTo("ППС-01");
        assertThat(created.version()).isEqualTo(1);
    }

    @Test
    void ropMustHaveTargetIndicatorAndPpsMustHavePoints() {
        assertThatThrownBy(() -> service.create(points("РОП-01", Category.ROP, new BigDecimal("20"), SEP_1), 1L))
                .isInstanceOf(FieldValidationException.class);
        assertThatThrownBy(() -> service.create(target("ППС-99", Category.PPS), 1L))
                .isInstanceOf(FieldValidationException.class);
        verify(indicators, never()).save(any());
    }

    @Test
    void pointsIndicatorWithoutBasePointsIsFieldError() {
        assertThatThrownBy(() -> service.create(points("ППС-02", Category.PPS, null, SEP_1), 1L))
                .isInstanceOf(FieldValidationException.class);
    }

    @Test
    void busyCodeIsConflict() {
        when(indicators.existsByCode("ППС-01")).thenReturn(true);

        assertThatThrownBy(() -> service.create(points("ППС-01", Category.PPS, new BigDecimal("20"), SEP_1), 1L))
                .isInstanceOf(ConflictException.class);
    }

    @Test
    void editCreatesNewVersionAndClosesPrevious() {
        Indicator indicator = existing();
        when(indicators.findById(10L)).thenReturn(Optional.of(indicator));

        service.update(10L, points("ППС-01", Category.PPS, new BigDecimal("30"), JAN_1), 1L);

        assertThat(indicator.getVersions()).hasSize(2);
        IndicatorVersion first = indicator.getVersions().getFirst();
        IndicatorVersion second = indicator.getVersions().getLast();
        assertThat(first.getValidTo()).isEqualTo(LocalDate.of(2026, 12, 31));
        assertThat(first.getBasePoints()).isEqualByComparingTo("20");
        assertThat(second.getVersionNo()).isEqualTo(2);
        assertThat(second.getBasePoints()).isEqualByComparingTo("30");
    }

    @Test
    void newVersionMustStartAfterPrevious() {
        Indicator indicator = existing();
        when(indicators.findById(10L)).thenReturn(Optional.of(indicator));

        assertThatThrownBy(() -> service.update(10L, points("ППС-01", Category.PPS, new BigDecimal("30"), SEP_1), 1L))
                .isInstanceOf(ConflictException.class)
                .hasMessageContaining("Редакции пересекаются");
        assertThat(indicator.getVersions()).hasSize(1);
    }

    @Test
    void ruleOnDateUsesVersionValidOnThatDate() {
        Indicator indicator = existing();
        when(indicators.findById(10L)).thenReturn(Optional.of(indicator));
        service.update(10L, points("ППС-01", Category.PPS, new BigDecimal("30"), JAN_1), 1L);

        assertThat(service.ruleOn(10L, LocalDate.of(2026, 12, 31)).basePoints()).isEqualByComparingTo("20");
        assertThat(service.ruleOn(10L, JAN_1).basePoints()).isEqualByComparingTo("30");
        assertThatThrownBy(() -> service.ruleOn(10L, LocalDate.of(2026, 8, 31)))
                .isInstanceOf(ConflictException.class)
                .hasMessageContaining("нет редакции");
    }
}
