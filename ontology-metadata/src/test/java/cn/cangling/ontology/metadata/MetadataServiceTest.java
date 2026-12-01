package cn.cangling.ontology.metadata;

import cn.cangling.ontology.core.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

class MetadataServiceTest {
    // Invalid inputs must fail before invoking any persistence operation.
    private final MetadataService service = new MetadataService(null);
    @ParameterizedTest @NullAndEmptySource
    @ValueSource(strings = {"Hazard", "has space", "1hazard", "bad-name"})
    void rejectsInvalidNames(String name) {
        assertValidation(() -> create(name, "地灾"));
    }
    @Test void rejectsLongNamesAndBlankLabels() {
        assertValidation(() -> create("a".repeat(129), "地灾"));
        assertValidation(() -> create("hazard", "  "));
        assertValidation(() -> create("hazard", "a".repeat(257)));
    }
    @Test void rejectsMissingAndDuplicateProperties() {
        var p = new PropertyDefinition("risk", "风险", PropertyType.STRING, true);
        invalid(null); invalid(List.of()); invalid(Arrays.asList((PropertyDefinition) null));
        invalid(List.of(p, p)); invalid(Collections.nCopies(257, p));
    }
    @Test void rejectsInvalidPropertyFields() {
        invalid(List.of(new PropertyDefinition("bad-name", "风险", PropertyType.STRING, true)));
        invalid(List.of(new PropertyDefinition("risk", " ", PropertyType.STRING, true)));
        invalid(List.of(new PropertyDefinition("risk", "风险", null, true)));
        assertValidation(() -> service.createObjectType(UUID.randomUUID(), "hazard", "隐患点", "x".repeat(4001),
                List.of(new PropertyDefinition("risk", "风险", PropertyType.STRING, true))));
    }
    @Test void rejectsUnboundedPagination() {
        assertValidation(() -> service.listObjectTypes(UUID.randomUUID(), 101, 0));
        assertValidation(() -> service.listObjectTypes(UUID.randomUUID(), 0, 0));
        assertValidation(() -> service.listObjectTypes(UUID.randomUUID(), 10, -1));
    }
    @Test void rejectsInvalidEnumConstraints() {
        var option=new PropertyDefinition.EnumOption("pending","待执行");
        invalid(List.of(new PropertyDefinition("status","状态",PropertyType.INTEGER,false,List.of(option))));
        invalid(List.of(new PropertyDefinition("status","状态",PropertyType.STRING,false,List.of(option,option))));
        invalid(List.of(new PropertyDefinition("status","状态",PropertyType.STRING,false,List.of(new PropertyDefinition.EnumOption(" ","Label")))));
        invalid(List.of(new PropertyDefinition("status","状态",PropertyType.STRING,false,List.of(new PropertyDefinition.EnumOption("code ","Label")))));
        invalid(List.of(new PropertyDefinition("status","状态",PropertyType.STRING,false,List.of(new PropertyDefinition.EnumOption("code"," ")))));
        invalid(List.of(new PropertyDefinition("status","状态",PropertyType.STRING,false,Arrays.asList((PropertyDefinition.EnumOption)null))));
        invalid(List.of(new PropertyDefinition("status","状态",PropertyType.STRING,false,Collections.nCopies(201,option))));
    }
    @Test void legacyPropertiesDefaultToUnrestrictedAndEnumOptionsAreImmutable() {
        assertTrue(new PropertyDefinition("name","名称",PropertyType.STRING,false).enumValues().isEmpty());
        var options=new ArrayList<>(List.of(new PropertyDefinition.EnumOption("pending","待执行")));
        var property=new PropertyDefinition("status","状态",PropertyType.STRING,false,options);options.clear();
        assertEquals(1,property.enumValues().size());assertThrows(UnsupportedOperationException.class,()->property.enumValues().clear());
    }
    @Test void rejectsLengthOnOtherTypesAndNonPositiveOrImpossibleEnumLengths() {
        invalid(List.of(new PropertyDefinition("name","Name",PropertyType.STRING,false,List.of(),0)));
        invalid(List.of(new PropertyDefinition("name","Name",PropertyType.TEXT,false,List.of(),10)));
        invalid(List.of(new PropertyDefinition("name","Name",PropertyType.STRING,false,List.of(new PropertyDefinition.EnumOption("long","Long")),2)));
    }
    @Test void rejectsInvalidNumericRanges() {
        for(var range:List.of(new PropertyDefinition.NumericRange("2","1",true,true),new PropertyDefinition.NumericRange("1","1",false,true),new PropertyDefinition.NumericRange("1","2",false,false),new PropertyDefinition.NumericRange("1.5",null,true,true),new PropertyDefinition.NumericRange("2147483648",null,true,true),new PropertyDefinition.NumericRange("NaN",null,true,true))){
            invalid(List.of(new PropertyDefinition("score","Score",PropertyType.INTEGER,false,List.of(),null,range)));
        }
        invalid(List.of(new PropertyDefinition("name","Name",PropertyType.STRING,false,List.of(),null,new PropertyDefinition.NumericRange("0",null,true,true))));
        invalid(List.of(new PropertyDefinition("score","Score",PropertyType.LONG,false,List.of(),null,new PropertyDefinition.NumericRange(null,"9223372036854775808",true,true))));
    }
    @Test void defaultsValidateAllConstraintsAndPreserveFalsyValues() {
        assertEquals(0,PropertyDefaults.value(new PropertyDefinition("score","Score",PropertyType.INTEGER,false,List.of(),null,null,new PropertyDefinition.DefaultValue("0"))));
        assertEquals(false,PropertyDefaults.value(new PropertyDefinition("flag","Flag",PropertyType.BOOLEAN,false,List.of(),null,null,new PropertyDefinition.DefaultValue("false"))));
        assertEquals("",PropertyDefaults.value(new PropertyDefinition("text","Text",PropertyType.STRING,false,List.of(),null,null,new PropertyDefinition.DefaultValue(""))));
        assertEquals(Long.MAX_VALUE,PropertyDefaults.value(new PropertyDefinition("seq","Seq",PropertyType.LONG,false,List.of(),null,null,new PropertyDefinition.DefaultValue("9223372036854775807"))));
        for(var type:List.of(PropertyType.INTEGER,PropertyType.BOOLEAN,PropertyType.DATE,PropertyType.TIMESTAMP,PropertyType.ATTACHMENT))invalid(List.of(new PropertyDefinition("bad","Bad",type,false,List.of(),null,null,new PropertyDefinition.DefaultValue("invalid"))));
        invalid(List.of(new PropertyDefinition("bad","Bad",PropertyType.STRING,false,List.of(),2,null,new PropertyDefinition.DefaultValue("long"))));
        invalid(List.of(new PropertyDefinition("bad","Bad",PropertyType.STRING,false,List.of(new PropertyDefinition.EnumOption("yes","Yes")),null,null,new PropertyDefinition.DefaultValue("no"))));
        invalid(List.of(new PropertyDefinition("bad","Bad",PropertyType.INTEGER,false,List.of(),null,new PropertyDefinition.NumericRange("0","10",true,false),new PropertyDefinition.DefaultValue("10"))));
        invalid(List.of(new PropertyDefinition("bad","Bad",PropertyType.STRING,true,List.of(),null,null,new PropertyDefinition.DefaultValue(""))));
        invalid(List.of(new PropertyDefinition("bad","Bad",PropertyType.TEXT,false,List.of(),null,null,new PropertyDefinition.DefaultValue(null))));
    }
    private void create(String apiName, String displayName) {
        service.createObjectType(UUID.randomUUID(), apiName, displayName, null,
                List.of(new PropertyDefinition("name", "Name", PropertyType.STRING, false)));
    }
    private void invalid(List<PropertyDefinition> properties) {
        assertValidation(() -> service.createObjectType(UUID.randomUUID(), "hazard", "隐患点", null, properties));
    }
    private void assertValidation(org.junit.jupiter.api.function.Executable action) {
        assertEquals(MetadataException.Kind.VALIDATION, assertThrows(MetadataException.class, action).kind());
    }
}
