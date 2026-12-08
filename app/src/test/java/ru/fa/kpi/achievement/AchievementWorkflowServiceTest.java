package ru.fa.kpi.achievement;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;
import ru.fa.kpi.common.Category;
import ru.fa.kpi.common.ConflictException;
import ru.fa.kpi.common.FieldValidationException;
import ru.fa.kpi.common.ForbiddenException;
import ru.fa.kpi.indicator.AccrualMethod;
import ru.fa.kpi.indicator.AchievementType;
import ru.fa.kpi.indicator.EvaluationType;
import ru.fa.kpi.indicator.IndicatorRule;
import ru.fa.kpi.indicator.IndicatorService;
import ru.fa.kpi.indicator.TargetDirection;
import ru.fa.kpi.period.PeriodService;
import ru.fa.kpi.user.Role;
import ru.fa.kpi.user.UserDto;
import ru.fa.kpi.user.UserService;

/**
 * Маршрут согласования без базы (PI25_VAK-143): возврат, отклонение, повторная отправка,
 * лимит повторений, выбор проверяющего. Сквозной сценарий с базой — AchievementFlowTests.
 */
@ExtendWith(MockitoExtension.class)
class AchievementWorkflowServiceTest {

    private static final long OWNER = 10L;
    private static final long COAUTHOR = 11L;
    private static final long ROP = 20L;
    private static final long PERIOD = 3L;

    @Mock
    private AchievementRepository achievements;
    @Mock
    private AchievementAccess access;
    @Mock
    private AchievementAssembler assembler;
    @Mock
    private DuplicateFinder duplicates;
    @Mock
    private IndicatorService indicators;
    @Mock
    private PeriodService periods;
    @Mock
    private UserService users;
    @Mock
    private ApplicationEventPublisher events;

    private SimpleMeterRegistry metrics;
    private AchievementWorkflowService service;

    @BeforeEach
    void setUp() {
        metrics = new SimpleMeterRegistry();
        service = new AchievementWorkflowService(achievements, access, assembler, duplicates, indicators, periods,
                users, events, metrics);
    }

    private static Achievement achievement(ResultStatus status) {
        Achievement achievement = new Achievement();
        achievement.setId(113L);
        achievement.setOwnerId(OWNER);
        achievement.setIndicatorId(5L);
        achievement.setIndicatorVersionId(50L);
        achievement.setPeriodId(PERIOD);
        achievement.setAchievementType(AchievementType.PUBLICATION);
        achievement.setStatus(status);
        Participant coauthor = new Participant();
        coauthor.setAchievement(achievement);
        coauthor.setUserId(COAUTHOR);
        achievement.getParticipants().add(coauthor);
        return achievement;
    }

    private static UserDto user(long id, Role... roles) {
        return new UserDto(id, "u" + id, "Сотрудник " + id, "Сотрудник", String.valueOf(id), null, null,
                List.of(roles), List.of(Category.PPS), List.of(), null, null, null, null, List.of(7L), List.of(),
                true, false);
    }

    private static IndicatorRule rule(Integer maxRepeats, boolean evidenceRequired) {
        return new IndicatorRule(5L, 50L, "PUB-01", "Статья ВАК", Category.PPS, EvaluationType.POINTS, "шт.",
                AchievementType.PUBLICATION, new BigDecimal("20"), AccrualMethod.INDIVIDUAL, BigDecimal.ONE,
                new BigDecimal("60"), maxRepeats, null, TargetDirection.AT_LEAST, false, false, evidenceRequired,
                "Ссылка на статью", false);
    }

    private Achievement stored(ResultStatus status) {
        Achievement achievement = achievement(status);
        when(achievements.findForUpdate(113L)).thenReturn(Optional.of(achievement));
        return achievement;
    }

    private double decisions(DecisionAction action) {
        var counter = metrics.find("kpi.achievement.decisions").tag("action", action.name()).counter();
        return counter == null ? 0 : counter.count();
    }

    @Nested
    class ReturnAndReject {

        private void ropMayDecide(boolean allowed) {
            when(users.getById(OWNER)).thenReturn(user(OWNER, Role.EMPLOYEE));
            when(access.canReturnOrReject(any(), any(), any())).thenReturn(allowed);
        }

        @ParameterizedTest
        @EnumSource(value = ResultStatus.class, names = {"ON_REVIEW", "REVIEWED"})
        void returnSendsBackToAuthorWithTrimmedComment(ResultStatus from) {
            Achievement achievement = stored(from);
            ropMayDecide(true);

            service.returnToAuthor(113L, ROP, "  Нет DOI  ");

            assertThat(achievement.getStatus()).isEqualTo(ResultStatus.RETURNED);
            assertThat(achievement.getLastComment()).isEqualTo("Нет DOI");
            assertThat(achievement.getDecisions()).singleElement().satisfies(decision -> {
                assertThat(decision.getAction()).isEqualTo(DecisionAction.RETURNED);
                assertThat(decision.getActorId()).isEqualTo(ROP);
                assertThat(decision.getComment()).isEqualTo("Нет DOI");
            });
            assertThat(decisions(DecisionAction.RETURNED)).isEqualTo(1);
            verify(events, never()).publishEvent(any());
        }

        @Test
        void rejectPublishesEventSoScoringCancelsAccruals() {
            Achievement achievement = stored(ResultStatus.REVIEWED);
            ropMayDecide(true);

            service.reject(113L, ROP, "Не относится к показателю");

            assertThat(achievement.getStatus()).isEqualTo(ResultStatus.REJECTED);
            verify(events).publishEvent(new AchievementRejected(113L, ROP));
            assertThat(decisions(DecisionAction.REJECTED)).isEqualTo(1);
        }

        @ParameterizedTest
        @EnumSource(value = ResultStatus.class, names = {"DRAFT", "RETURNED", "APPROVED", "REJECTED", "REVISION"})
        void onlyResultsUnderReviewOrApprovalCanBeReturned(ResultStatus from) {
            Achievement achievement = stored(from);

            assertThatThrownBy(() -> service.returnToAuthor(113L, ROP, "Причина"))
                    .isInstanceOf(ConflictException.class);
            assertThat(achievement.getStatus()).isEqualTo(from);
            assertThat(achievement.getDecisions()).isEmpty();
        }

        @Test
        void coauthorCannotReturnOwnAchievement() {
            stored(ResultStatus.ON_REVIEW);

            assertThatThrownBy(() -> service.reject(113L, COAUTHOR, "Причина"))
                    .isInstanceOf(ForbiddenException.class)
                    .hasMessageContaining("собственное");
            verify(events, never()).publishEvent(any());
        }

        @Test
        void outsiderCannotReject() {
            Achievement achievement = stored(ResultStatus.ON_REVIEW);
            ropMayDecide(false);

            assertThatThrownBy(() -> service.reject(113L, 99L, "Причина"))
                    .isInstanceOf(ForbiddenException.class);
            assertThat(achievement.getStatus()).isEqualTo(ResultStatus.ON_REVIEW);
        }

        @Test
        void closedPeriodBlocksDecision() {
            Achievement achievement = stored(ResultStatus.ON_REVIEW);
            when(periods.requireOpen(PERIOD)).thenThrow(new ConflictException("Период закрыт"));

            assertThatThrownBy(() -> service.returnToAuthor(113L, ROP, "Причина"))
                    .isInstanceOf(ConflictException.class)
                    .hasMessage("Период закрыт");
            assertThat(achievement.getStatus()).isEqualTo(ResultStatus.ON_REVIEW);
        }
    }

    @Nested
    class Submit {

        private void noDuplicates() {
            when(duplicates.strict(any(), any(), any(), anyLong())).thenReturn(Optional.empty());
        }

        private void freeRop() {
            when(users.getById(OWNER)).thenReturn(user(OWNER, Role.EMPLOYEE));
            when(users.reviewersOf(Set.of(7L))).thenReturn(Set.of(ROP));
            when(duplicates.find(any())).thenReturn(List.of());
        }

        @Test
        void returnedAchievementCanBeResubmittedAndCommentIsCleared() {
            Achievement achievement = stored(ResultStatus.RETURNED);
            achievement.setLastComment("Нет DOI");
            when(indicators.rule(50L)).thenReturn(rule(null, false));
            noDuplicates();
            freeRop();

            service.submit(113L, OWNER);

            assertThat(achievement.getStatus()).isEqualTo(ResultStatus.ON_REVIEW);
            assertThat(achievement.getLastComment()).isNull();
            assertThat(achievement.getReviewerKind()).isEqualTo(ReviewerKind.ROP);
            assertThat(decisions(DecisionAction.SUBMITTED)).isEqualTo(1);
        }

        @Test
        void onlyAuthorSubmits() {
            stored(ResultStatus.DRAFT);

            assertThatThrownBy(() -> service.submit(113L, COAUTHOR)).isInstanceOf(ForbiddenException.class);
        }

        @Test
        void evidenceIsRequiredWhenIndicatorSaysSo() {
            stored(ResultStatus.DRAFT);
            when(indicators.rule(50L)).thenReturn(rule(null, true));

            assertThatThrownBy(() -> service.submit(113L, OWNER))
                    .isInstanceOfSatisfying(FieldValidationException.class, e -> assertThat(e.getErrors())
                            .containsEntry("evidence", "Приложите подтверждающий документ: Ссылка на статью"));
        }

        @Test
        void strictDuplicateIsConflict() {
            stored(ResultStatus.DRAFT);
            when(indicators.rule(50L)).thenReturn(rule(null, false));
            Achievement other = achievement(ResultStatus.APPROVED);
            other.setId(77L);
            when(duplicates.strict(any(), any(), any(), anyLong())).thenReturn(Optional.of(other));

            assertThatThrownBy(() -> service.submit(113L, OWNER))
                    .isInstanceOf(ConflictException.class)
                    .hasMessageContaining("#77");
        }

        @Test
        void repeatsLimitCountsOtherSubmittedResults() {
            Achievement achievement = stored(ResultStatus.DRAFT);
            when(indicators.rule(50L)).thenReturn(rule(2, false));
            noDuplicates();
            when(achievements.countByOwnerIdAndIndicatorIdAndPeriodIdAndStatusInAndIdNot(eq(OWNER), eq(5L), eq(PERIOD),
                    any(), eq(113L))).thenReturn(2L);

            assertThatThrownBy(() -> service.submit(113L, OWNER))
                    .isInstanceOf(ConflictException.class)
                    .hasMessage("По показателю PUB-01 за период можно начислить не больше 2 раз");
            assertThat(achievement.getStatus()).isEqualTo(ResultStatus.DRAFT);
        }

        @Test
        void belowRepeatsLimitIsSubmitted() {
            Achievement achievement = stored(ResultStatus.DRAFT);
            when(indicators.rule(50L)).thenReturn(rule(2, false));
            noDuplicates();
            when(achievements.countByOwnerIdAndIndicatorIdAndPeriodIdAndStatusInAndIdNot(eq(OWNER), eq(5L), eq(PERIOD),
                    any(), eq(113L))).thenReturn(1L);
            freeRop();

            service.submit(113L, OWNER);

            assertThat(achievement.getStatus()).isEqualTo(ResultStatus.ON_REVIEW);
        }

        @Test
        void ropOwnerIsCheckedByDirector() {
            Achievement achievement = stored(ResultStatus.DRAFT);
            when(indicators.rule(50L)).thenReturn(rule(null, false));
            noDuplicates();
            when(users.getById(OWNER)).thenReturn(user(OWNER, Role.EMPLOYEE, Role.REVIEWER));
            when(duplicates.find(any())).thenReturn(List.of());

            service.submit(113L, OWNER);

            assertThat(achievement.getReviewerKind()).isEqualTo(ReviewerKind.DIRECTOR);
            assertThat(achievement.getDecisions()).singleElement()
                    .satisfies(decision -> assertThat(decision.getComment()).contains("директор"));
        }

        @Test
        void whenOnlyRopIsCoauthorDirectorChecks() {
            Achievement achievement = stored(ResultStatus.DRAFT);
            when(indicators.rule(50L)).thenReturn(rule(null, false));
            noDuplicates();
            when(users.getById(OWNER)).thenReturn(user(OWNER, Role.EMPLOYEE));
            when(users.reviewersOf(Set.of(7L))).thenReturn(Set.of(COAUTHOR));
            when(duplicates.find(any())).thenReturn(List.of());

            service.submit(113L, OWNER);

            assertThat(achievement.getReviewerKind()).isEqualTo(ReviewerKind.DIRECTOR);
        }
    }

    @Nested
    class ReviewAndApprove {

        @Test
        void possibleDuplicateNeedsReviewerComment() {
            Achievement achievement = stored(ResultStatus.ON_REVIEW);
            achievement.setPossibleDuplicate(true);
            when(users.getById(OWNER)).thenReturn(user(OWNER, Role.EMPLOYEE));
            when(access.canReview(any(), any(), any())).thenReturn(true);

            assertThatThrownBy(() -> service.review(113L, ROP, "  "))
                    .isInstanceOfSatisfying(FieldValidationException.class,
                            e -> assertThat(e.getErrors()).containsKey("comment"));
            assertThat(achievement.getStatus()).isEqualTo(ResultStatus.ON_REVIEW);
        }

        @Test
        void approveOnlyAfterReview() {
            stored(ResultStatus.ON_REVIEW);

            assertThatThrownBy(() -> service.approve(113L, 30L, null))
                    .isInstanceOf(ConflictException.class)
                    .hasMessageContaining("отдельные решения");
            verify(events, never()).publishEvent(any());
        }
    }
}
