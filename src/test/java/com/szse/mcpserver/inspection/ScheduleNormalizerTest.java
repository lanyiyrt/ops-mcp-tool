package com.szse.mcpserver.inspection;
import com.szse.mcpserver.inspection.schedule.ScheduleNormalizer;
import com.szse.mcpserver.inspection.model.InspectionException;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.assertj.core.api.Assertions.*;

class ScheduleNormalizerTest {
    private final ScheduleNormalizer normalizer=new ScheduleNormalizer();
    @Test void normalizesAnExplicitWeekdayRule() {
        var result=normalizer.normalize(Map.of("type","WEEKLY","time","09:00",
                "days_of_week",List.of("MON","TUE","WED","THU","FRI")),"Asia/Shanghai");
        assertThat(result).containsEntry("expression","0 0 9 * * MON,TUE,WED,THU,FRI");
        assertThat((List<?>)result.get("next_runs")).hasSize(3);
    }
    @Test void refusesOneOffWrongDialectAndAmbiguousTime() {
        assertThatThrownBy(() -> normalizer.normalize(Map.of("type","ONCE"),"Asia/Shanghai")).isInstanceOf(InspectionException.class);
        assertThatThrownBy(() -> normalizer.normalize(Map.of("type","RAW_CRON","dialect","UNIX_5","expression","0 9 * * *"),"Asia/Shanghai")).isInstanceOf(InspectionException.class);
        assertThatThrownBy(() -> normalizer.normalize(Map.of("type","DAILY","time","早上"),"Asia/Shanghai")).isInstanceOf(InspectionException.class);
    }
}
