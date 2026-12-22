package com.smfreports.tcpip;

import java.io.*;

import com.blackhillsoftware.json.EasySmfGsonBuilder;
import com.blackhillsoftware.smf.*;
import com.blackhillsoftware.smf.smf119.*;
import com.blackhillsoftware.smf.smf119.zert.*;
import com.google.gson.Gson;

public class ZertDetailToJson 
{
	public static void main(String[] args) throws IOException, IllegalArgumentException 
	{
        if (args.length < 1)
        {
            System.out.println("Usage: ZertDetailToJson <input-name>");
            System.out.println("<input-name> can be filename, //DD:DDNAME or //'DATASET.NAME'");          
            return;
        }
		
        Gson gson = customizeGson();
        
		try (SmfRecordReader reader = SmfRecordReader
				.fromName(args[0])
				.include(119,11) // zERT detail
				)
		{
			reader.stream()
				.map(record -> Smf119Record.from(record))
                .forEach(r119 -> 
                System.out.println(gson.toJson(r119))
                );     
		}
		System.out.println("Finished");
	}

	private static Gson customizeGson() 
	{
		// Setup Gson to generate JSON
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
                
                .exclude("smf119scSaFlags") 
                .exclude("smf119scSaEDate") 
                .exclude("smf119scSaETime") 
                .exclude("smf119scSaSDate") 
                .exclude("smf119scSaSTime") 
                .exclude("smf119scSaSecFlags") 
                .exclude("smf119scSaSecProtos") // flags

                // The individual flags are emitted as named booleans.
                .exclude("smf119scTlsCryptoFlags")
                .exclude("smf119scTlsFlags")
                .exclude("smf119scSshCryptoFlags")
                .exclude("smf119scSshFlags")
                .exclude("smf119scIPSecTunFlags")

                .exclude("smf119scTlsSessionIdLen")
                .exclude("smf119scTlsSCertSerialLen")
                .exclude("smf119scTlsSCertTimeType")
                .exclude("smf119scTlsCCertSerialLen")
                .exclude("smf119scTlsCCertTimeType")
                .exclude("smf119scSshSKeyFpLen")
                .exclude("smf119scSshCKeyFpLen")
                .exclude("smf119scSshSCertSerialLen")
                .exclude("smf119scSshSCertTimeType")
                .exclude("smf119scSshCCertSerialLen")
                .exclude("smf119scSshCCertTimeType")
                .exclude("smf119scIPSecLclCertSerialLen")
                .exclude("smf119scIPSecLclCertTimeType")
                .exclude("smf119scIPSecRmtCertSerialLen")
                .exclude("smf119scIPSecRmtCertTimeType")
                .exclude("smf119scDnLen")

                // Replace binary token entries with their hexadecimal values.
                .exclude("smf119scTlsSessionId")
                .calculateEntry(ZertDetailTLSSection.class, "smf119scTlsSessionId",
                        section -> section.smf119scTlsSessionId() != null ?
                                section.smf119scTlsSessionId().asHex()
                                : null)
                .exclude("smf119scTlsSCertSerial")
                .calculateEntry(ZertDetailTLSSection.class, "smf119scTlsSCertSerial",
                        section -> section.smf119scTlsSCertSerial() != null ?
                                section.smf119scTlsSCertSerial().asHex()
                                : null)
                .exclude("smf119scTlsCCertSerial")
                .calculateEntry(ZertDetailTLSSection.class, "smf119scTlsCCertSerial",
                        section -> section.smf119scTlsCCertSerial() != null ?
                                section.smf119scTlsCCertSerial().asHex()
                                : null)

                .exclude("smf119scSshSKeyFp")
                .calculateEntry(ZertDetailSSHSection.class, "smf119scSshSKeyFp",
                        section -> section.smf119scSshSKeyFp() != null ?
                                section.smf119scSshSKeyFp().asHex()
                                : null)
                .exclude("smf119scSshCKeyFp")
                .calculateEntry(ZertDetailSSHSection.class, "smf119scSshCKeyFp",
                        section -> section.smf119scSshCKeyFp() != null ?
                                section.smf119scSshCKeyFp().asHex()
                                : null)
                .exclude("smf119scSshSCertSerial")
                .calculateEntry(ZertDetailSSHSection.class, "smf119scSshSCertSerial",
                        section -> section.smf119scSshSCertSerial() != null ?
                                section.smf119scSshSCertSerial().asHex()
                                : null)
                .exclude("smf119scSshCCertSerial")
                .calculateEntry(ZertDetailSSHSection.class, "smf119scSshCCertSerial",
                        section -> section.smf119scSshCCertSerial() != null ?
                                section.smf119scSshCCertSerial().asHex()
                                : null)

                .exclude("smf119scIPSecLclCertSerial")
                .calculateEntry(ZertDetailIPSecSection.class, "smf119scIPSecLclCertSerial",
                        section -> section.smf119scIPSecLclCertSerial() != null ?
                                section.smf119scIPSecLclCertSerial().asHex()
                                : null)
                .exclude("smf119scIPSecRmtCertSerial")
                .calculateEntry(ZertDetailIPSecSection.class, "smf119scIPSecRmtCertSerial",
                        section -> section.smf119scIPSecRmtCertSerial() != null ?
                                section.smf119scIPSecRmtCertSerial().asHex()
                                : null)

                .createGson();
	}
}
