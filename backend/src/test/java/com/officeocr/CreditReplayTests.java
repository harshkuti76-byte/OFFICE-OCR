package com.officeocr;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.officeocr.dto.InternalOcrDtos.*;
import com.officeocr.extraction.FieldMappingService;
import com.officeocr.conflict.CandidateMergeService;
import com.officeocr.service.*;
import java.util.*;
import java.nio.file.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest
@EnabledIfSystemProperty(named="credit.replay",matches=".+")
class CreditReplayTests {
    @Autowired ProcessingSessionService sessions;
    @Autowired FieldMappingService mapping;
    @Autowired CandidateMergeService merger;
    @Autowired ProcessingCleanupService cleanup;

    @Test void replay() throws Exception {
        var mapper=new ObjectMapper();
        var docs=mapper.readValue(Path.of(System.getProperty("credit.replay")).toFile(),InternalDocumentResultDto[].class);
        var created=sessions.createSession();
        var session=created.session();
        try {
            mapping.mapResults(session,new InternalJobResultDto("replay","COMPLETED",List.of(docs),List.of()));
            merger.mergeAndDetectConflicts(session);
            var state=new TreeMap<String,String>();
            for(var f:session.getFields().values()){

                String key=f.getFieldCode();
                if(Set.of("PCIBIL'","PCIBILDATE'","PCRIFDATE'","PCRIF'").contains(key))
                    System.out.println("REPLAY "+key+" "+f.getStatus()+" "+f.getValue()+" "+f.getCandidates().size());
                state.put(key,f.getStatus()+"|"+f.getValue());
            }
            System.out.println("REPLAY fields="+state.size()+" rejected="+session.getErrors().size());
            var output=System.getProperty("credit.preview");
            if(output!=null)mapper.writeValue(Path.of(output).toFile(),session.getFields().values().stream()
                    .filter(f -> f.getRowNumber()==51 || f.getRowNumber()==52).toList());
            for(String err:session.getErrors())System.out.println("REPLAY "+(err.contains("PAN does")?"PAN mismatch":err.contains("subject name")?"name mismatch":"other"));
            var prior=System.getProperty("credit.prior");
            if(prior!=null){
                var before=mapper.readValue(Path.of(prior).toFile(),Map.class);
                var changed=state.keySet().stream().filter(k->!Objects.equals(before.get(k),state.get(k))).toList();
                System.out.println("REPLAY changed="+changed);
                org.junit.jupiter.api.Assertions.assertEquals(56,state.size());
                org.junit.jupiter.api.Assertions.assertTrue(Set.of("PCIBIL'","PCIBILDATE'").containsAll(changed));
                for (String key : List.of("PCIBIL'","PCIBILDATE'")) {
                    var field=session.getFields().get(key);
                    org.junit.jupiter.api.Assertions.assertEquals("EXTRACTED",field.getStatus());
                    org.junit.jupiter.api.Assertions.assertNotNull(field.getCandidates().get(0).getEvidence().ocrConfidence());
                }
            } else mapper.writeValue(Path.of(System.getProperty("credit.replay")+".state").toFile(),state);
        } finally {cleanup.deleteSession(session.getSessionId(),created.accessToken());}
    }
}
