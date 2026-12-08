package ru.fa.kpi.indicator;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import ru.fa.kpi.common.Category;

/**
 * Каждое поле редакции попадает в ответ справочника и истории редакций (PI25_VAK-151).
 * Два набора флагов (true/false и наоборот) ловят перестановку логических полей.
 */
class IndicatorMapperTest {

    private static Indicator indicator(boolean archived) {
        Indicator indicator = new Indicator();
        indicator.setId(11L);
        indicator.setCode("PUB-01");
        indicator.setCategory(Category.PPS);
        indicator.setArchived(archived);
        return indicator;
    }

    private static IndicatorVersion version(Indicator indicator, boolean flag) {
        IndicatorVersion version = new IndicatorVersion();
        version.setId(21L);
        version.setIndicator(indicator);
        version.setVersionNo(3);
        version.setName("Статья в журнале ВАК");
        version.setMethodology("Методика 2026");
        version.setEvaluationType(EvaluationType.POINTS);
        version.setUnit("шт.");
        version.setAchievementType(AchievementType.PUBLICATION);
        version.setBasePoints(new BigDecimal("20.00"));
        version.setAccrualMethod(AccrualMethod.INDIVIDUAL);
        version.setTargetValue(new BigDecimal("5"));
        version.setDirection(TargetDirection.AT_LEAST);
        version.setPercent(flag);
        version.setCoefficient(new BigDecimal("1.5"));
        version.setMaxPoints(new BigDecimal("60.00"));
        version.setMaxRepeats(4);
        version.setRequired(!flag);
        version.setRequiresProgram(flag);
        version.setEvidence("Ссылка на статью");
        version.setEvidenceRequired(!flag);
        version.setValidFrom(LocalDate.of(2026, 9, 1));
        version.setValidTo(LocalDate.of(2026, 12, 31));
        version.setCreatedAt(Instant.parse("2026-09-01T10:00:00Z"));
        return version;
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void indicatorDtoCarriesEveryVersionField(boolean flag) {
        Indicator indicator = indicator(!flag);

        IndicatorDto dto = IndicatorMapper.toDto(indicator, version(indicator, flag));

        assertThat(dto).isEqualTo(new IndicatorDto(11L, "PUB-01", "Статья в журнале ВАК", Category.PPS,
                EvaluationType.POINTS, "шт.", new BigDecimal("20.00"), AccrualMethod.INDIVIDUAL,
                AchievementType.PUBLICATION, new BigDecimal("5"), flag, TargetDirection.AT_LEAST,
                new BigDecimal("1.5"), new BigDecimal("60.00"), 4, flag, "Ссылка на статью", "Методика 2026",
                !flag, !flag, 3, LocalDate.of(2026, 9, 1), LocalDate.of(2026, 12, 31), !flag));
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void versionDtoCarriesEveryVersionField(boolean flag) {
        IndicatorVersionDto dto = IndicatorMapper.toDto(version(indicator(false), flag));

        assertThat(dto).isEqualTo(new IndicatorVersionDto(3, "Статья в журнале ВАК", Category.PPS,
                EvaluationType.POINTS, "шт.", new BigDecimal("20.00"), AccrualMethod.INDIVIDUAL,
                AchievementType.PUBLICATION, new BigDecimal("5"), flag, TargetDirection.AT_LEAST,
                new BigDecimal("1.5"), new BigDecimal("60.00"), 4, flag, "Ссылка на статью", "Методика 2026",
                !flag, !flag, LocalDate.of(2026, 9, 1), LocalDate.of(2026, 12, 31),
                Instant.parse("2026-09-01T10:00:00Z")));
    }
}
