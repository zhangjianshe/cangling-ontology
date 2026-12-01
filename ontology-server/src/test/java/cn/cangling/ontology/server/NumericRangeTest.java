package cn.cangling.ontology.server;
import cn.cangling.ontology.core.*;
import com.fasterxml.jackson.databind.*;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
class NumericRangeTest {
    private final ObjectMapper json=new ObjectMapper().enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);
    private JsonNode definition(PropertyType type,PropertyDefinition.NumericRange range){return json.valueToTree(Map.of("properties",List.of(new PropertyDefinition("score","Score",type,false,List.of(),null,range))));}
    @Test void allBoundaryModesAndOptionalNullAreEnforced() throws Exception {
        for(boolean minimumInclusive:List.of(true,false))for(boolean maximumInclusive:List.of(true,false)){
            var def=definition(PropertyType.DECIMAL,new PropertyDefinition.NumericRange("0","100",minimumInclusive,maximumInclusive));
            assertDoesNotThrow(()->ObjectInstanceController.validate(def,json.readTree("{\"score\":50}")));
            assertDoesNotThrow(()->ObjectInstanceController.validate(def,json.readTree("{\"score\":null}")));
            for(String value:List.of("-1","101"))assertThrows(Exception.class,()->ObjectInstanceController.validate(def,json.readTree("{\"score\":"+value+"}")));
            if(minimumInclusive)assertDoesNotThrow(()->ObjectInstanceController.validate(def,json.readTree("{\"score\":0}")));else assertThrows(Exception.class,()->ObjectInstanceController.validate(def,json.readTree("{\"score\":0}")));
            if(maximumInclusive)assertDoesNotThrow(()->ObjectInstanceController.validate(def,json.readTree("{\"score\":100}")));else assertThrows(Exception.class,()->ObjectInstanceController.validate(def,json.readTree("{\"score\":100}")));
        }
    }
    @Test void longAndDecimalBoundsAreComparedExactly() throws Exception {
        var longDef=definition(PropertyType.LONG,new PropertyDefinition.NumericRange("9223372036854775806",null,true,true));
        assertDoesNotThrow(()->ObjectInstanceController.validate(longDef,json.readTree("{\"score\":9223372036854775807}")));
        assertThrows(Exception.class,()->ObjectInstanceController.validate(longDef,json.readTree("{\"score\":9223372036854775805}")));
        var decimalDef=definition(PropertyType.DECIMAL,new PropertyDefinition.NumericRange("0.10000000000000000001","0.10000000000000000002",true,false));
        assertDoesNotThrow(()->ObjectInstanceController.validate(decimalDef,json.readTree("{\"score\":0.10000000000000000001}")));
        assertThrows(Exception.class,()->ObjectInstanceController.validate(decimalDef,json.readTree("{\"score\":0.10000000000000000002}")));
        assertThrows(Exception.class,()->ObjectInstanceController.validate(decimalDef,json.readTree("{\"score\":0.1}")));
    }
}
