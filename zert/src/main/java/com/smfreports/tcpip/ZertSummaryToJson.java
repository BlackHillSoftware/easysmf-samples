package com.smfreports.tcpip;

import java.io.IOException;

import com.blackhillsoftware.json.EasySmfGsonBuilder;
import com.blackhillsoftware.smf.SmfRecordReader;
import com.blackhillsoftware.smf.smf119.Smf119Record;
import com.blackhillsoftware.smf.smf119.zert.ZertSummaryIPSecSection;
import com.blackhillsoftware.smf.smf119.zert.ZertSummaryTLSSection;
import com.google.gson.Gson;

import static com.blackhillsoftware.smf.smf119.zert.ZertSummaryCommonSection.SMF119SS_S2Len_V2;
import static com.blackhillsoftware.smf.smf119.zert.ZertSummaryCommonSection.SMF119SS_S4Len_V2;

public class ZertSummaryToJson
{
    public static void main(String[] args) throws IOException, IllegalArgumentException
    {
        if (args.length < 1)
        {
            System.out.println("Usage: ZertSummaryToJson <input-name>");
            System.out.println("<input-name> can be filename, //DD:DDNAME or //'DATASET.NAME'");
            return;
        }

        Gson gson = customizeGson();

        try (SmfRecordReader reader = SmfRecordReader
                .fromName(args[0])
                .include(119, 12)) // zERT summary
        {
            reader.stream()
                    .map(record -> Smf119Record.from(record))
                    .forEach(r119 -> System.out.println(gson.toJson(r119)));
        }
        System.out.println("Finished");
    }

    private static Gson customizeGson()
    {
        return new EasySmfGsonBuilder()
                //.setPrettyPrinting()       // pretty printing = human readable
                .includeUnsetFlags(false)

                // exclude various fields that are not useful
                .exclude("selfDefiningSection")

                .exclude("hasSubtypes")
                .exclude("recordLength")
                .exclude("recordType")
                .exclude("smfDate") // use combined date/time
                .exclude("smfTime")
                .exclude("subSystem")
                .exclude("subType")
                .exclude("smf119hdFlags") // raw value is not useful
                .exclude("smf119hdLength")
                .exclude("smf119hdSegDesc")
                .exclude("smf119hdSid")
                .exclude("smf119hdSp2")
                .exclude("smf119hdSp3")
                .exclude("smf119hdSp4")
                .exclude("smf119hdSsi")
                .exclude("smf119hdDate")
                .exclude("smf119hdTime")
                .exclude("smf119hdType")
                .exclude("smf119hdVs2")
                .exclude("smf119hdsub")
                .exclude("smf119ssSaFlags")
                .exclude("smf119ssSaSecProtos")

                // The individual flags are emitted as named booleans.
                .exclude("smf119ssTlsCryptoFlags")
                .exclude("smf119ssSshCryptoFlags")

                .exclude("smf119ssTlsSCertSerialLen")
                .exclude("smf119ssTlsSCertTimeType")
                .exclude("smf119ssTlsCCertSerialLen")
                .exclude("smf119ssTlsCCertTimeType")
                .exclude("smf119ssIPSecLclCertSerialLen")
                .exclude("smf119ssIPSecLclCertTimeType")
                .exclude("smf119ssIPSecRmtCertSerialLen")
                .exclude("smf119ssIPSecRmtCertTimeType")
                .exclude("smf119ssDnLen")

                // Certificate serial numbers are available in version 2 sections.
                .exclude("smf119ssTlsSCertSerial")
                .calculateEntry(ZertSummaryTLSSection.class, "smf119ssTlsSCertSerial",
                        section -> section.length() >= SMF119SS_S2Len_V2 && section.smf119ssTlsSCertSerialLen() > 0 ?
                                section.smf119ssTlsSCertSerial().asHex()
                                : null)
                .exclude("smf119ssTlsCCertSerial")
                .calculateEntry(ZertSummaryTLSSection.class, "smf119ssTlsCCertSerial",
                        section -> section.length() >= SMF119SS_S2Len_V2 && section.smf119ssTlsCCertSerialLen() > 0 ?
                                section.smf119ssTlsCCertSerial().asHex()
                                : null)

                .exclude("smf119ssIPSecLclCertSerial")
                .calculateEntry(ZertSummaryIPSecSection.class, "smf119ssIPSecLclCertSerial",
                        section -> section.length() >= SMF119SS_S4Len_V2 && section.smf119ssIPSecLclCertSerialLen() > 0 ?
                                section.smf119ssIPSecLclCertSerial().asHex()
                                : null)
                .exclude("smf119ssIPSecRmtCertSerial")
                .calculateEntry(ZertSummaryIPSecSection.class, "smf119ssIPSecRmtCertSerial",
                        section -> section.length() >= SMF119SS_S4Len_V2 && section.smf119ssIPSecRmtCertSerialLen() > 0 ?
                                section.smf119ssIPSecRmtCertSerial().asHex()
                                : null)

                .createGson();
    }
}
