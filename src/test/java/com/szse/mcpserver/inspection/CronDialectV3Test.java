package com.szse.mcpserver.inspection;
import com.szse.mcpserver.inspection.schedule.ScheduleNormalizer;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;
class CronDialectV3Test {
    private final ScheduleNormalizer rules=new ScheduleNormalizer();
    @Test void unixExpressionIsPreservedAndNamesDoNotBecomeSpringExtensions() {
        assertThat(rules.validateExpression("0 9 * * WED","UNIX_5","Asia/Shanghai")).containsEntry("expression","0 9 * * WED").containsEntry("dialect","UNIX_5").doesNotContainKey("next_runs");
        assertThat(rules.validateExpression("0 9 * JUL MON","UNIX_5","Asia/Shanghai")).containsEntry("expression","0 9 * JUL MON");
    }
    @Test void wrongFieldCountAndQuartzExtensionsAndInvalidZoneAreRejected() {
        for(String cron:new String[]{"0 0 9 * * *","0 9 L * *","0 9 * * MON#2","99 9 * * *"})assertThatThrownBy(()->rules.validateExpression(cron,"UNIX_5","Asia/Shanghai")).isInstanceOf(com.szse.mcpserver.inspection.model.InspectionException.class);
        assertThatThrownBy(()->rules.validateExpression("0 9 * * *","UNIX_5","not-a-zone")).hasMessageContaining("时区");
        assertThatThrownBy(()->rules.validateExpression("0 9 * * *","UNCONFIRMED","Asia/Shanghai")).hasMessageContaining("方言");
    }
    @Test void springKeepsSixFieldsAndNextRunPreview() {
        assertThat(rules.validateExpression("0 0 9 * * *","SPRING_6","Asia/Shanghai")).containsEntry("expression","0 0 9 * * *").containsKey("next_runs");
    }
}
