package com.visionguard.backend.product;

import com.visionguard.backend.dto.*;
import com.visionguard.backend.entity.*;
import com.visionguard.backend.service.InspectionException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import java.time.Instant;
import java.util.List;
import static com.visionguard.backend.dto.AnalysisResult.*;
import static org.assertj.core.api.Assertions.*;

class ProductProfilesTest {
    @ParameterizedTest @EnumSource(DefectDto.Type.class)
    void everyCategoryBelongsToExactlyOneClosedProduct(DefectDto.Type type) {
        var owners=java.util.Arrays.stream(ProductType.values()).filter(p -> p.defects().contains(type)).toList();
        assertThat(owners).hasSize(1);
        var result=new AnalysisResult(PreliminaryStatus.DEFECTS_DETECTED,
                List.of(new DefectDto(type,Severity.HIGH,"Parte visible","Daño visible")),Severity.HIGH,"Daño",List.of("Revisar"));
        owners.getFirst().validate(result);
        var other=owners.getFirst()==ProductType.BOX?ProductType.USB_CABLE:ProductType.BOX;
        assertThatThrownBy(() -> other.validate(result)).isInstanceOf(InspectionException.class);
        var entity=new InspectionEntity("ID",Instant.now(),PreliminaryStatus.DEFECTS_DETECTED,Severity.HIGH,"Daño",List.of("Revisar"),null,null,other);
        assertThatThrownBy(() -> entity.addDefect(new DefectEntity(type,Severity.HIGH,"Parte","Daño"))).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void productEnumRejectsGeneralUnknownAndCaseVariantsForInspections() {
        for (String value:List.of("GENERAL","usb_cable","CABLE","","BOX; DROP TABLE inspections"))
            assertThatThrownBy(() -> ProductType.parse(value)).isInstanceOf(InspectionException.class);
        assertThat(ProductType.parse(null)).isNull();
    }
}
