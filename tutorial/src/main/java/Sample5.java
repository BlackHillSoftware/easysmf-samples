import java.io.IOException;
import java.util.HashSet;
import java.util.Set;
import static java.util.Comparator.comparing;

import com.blackhillsoftware.smf.SmfRecord;
import com.blackhillsoftware.smf.SmfRecordReader;
import com.blackhillsoftware.smf.smf30.*;

/**
 * This sample shows how to access sections where a section may be repeated, 
 * e.g. EXCP sections.
 * The sections are returned in a List<T>
 * The program lists each job/step/program that includes a STEPLIB.
 * Each job/step number/step name/program name combination is
 * listed only once.
 * Jobs where the Job name begins with the userid are excluded.
 * 
 * The report is designed to demonstrate the use of lists of  
 * sections, it is not meant to suggest that any action needs
 * to be taken for jobs with a STEPLIB.
 *
 */

public class Sample5 
{
    public static void main(String[] args) throws IOException                                   
    {                
        // Use a Set to store job-step-program combinations. New items can
        // only be added if there is not already an equal() entry in the 
        // set - thus eliminating duplicates.
        // Specifically we are using a HashSet which uses a hash table to 
        // store entries and check for duplicates
        Set<JobStepProgram> jobStepPrograms = new HashSet<JobStepProgram>();
        
        // If we received no arguments, open DD INPUT
        // otherwise use the first argument as the file 
        // name to read.
        
        // SmfRecordReader.fromName(...) accepts a filename, a DD name in the
        // format //DD:DDNAME or MVS dataset name in the form //'DATASET.NAME'
        
        try (SmfRecordReader reader = SmfRecordReader.fromName(args[0])) 
        {
            reader.include(30,4); // SMF type 30 subtype 4 : Step End records
            
            // read and process records
            for (SmfRecord record : reader)
            {
                // create a type 30 record 
                Smf30Record r30 = Smf30Record.from(record);
                
                // ignore jobs where the job name starts with the userid
                if (!r30.identificationSection().smf30jbn()
                        .startsWith(r30.identificationSection().smf30rud()))
                {            
                    // Loop through the EXCP sections. Some records will have
                    // no EXCP sections - in that case the list is empty and
                    // we go through the loop zero times.
                    for (ExcpSection excp : r30.excpSections())
                    {
                        if (excp.smf30ddn().equals("STEPLIB"))
                        {
                            // add() returns false if there is a duplicate entry - 
                            // we ignore that because we don't need to know.
                            jobStepPrograms.add(new JobStepProgram(r30));    
                        }
                    }
                }
            }                                                                           
        }
        
        // write headings
        System.out.format("%-10s %6s  %-10s %-10s%n",
                "Job Name", "Step #", "Step Name", "Program");
        
        // Stream and sort entries, and write the details. 
        jobStepPrograms.stream()
            .sorted(
                    comparing(JobStepProgram::jobname)
                    .thenComparing(JobStepProgram::stepnumber)
                    .thenComparing(JobStepProgram::stepname)
                    .thenComparing(JobStepProgram::programname))
            .forEachOrdered( entry ->
                    System.out.format("%-10s %6d  %-10s %-10s%n",
                    entry.jobname(),
                    entry.stepnumber(),
                    entry.stepname(),
                    entry.programname()));
        
        
        System.out.println("Done");
    }
    
    // The four components identify a unique job, step and program combination.
    private record JobStepProgram(
            String jobname,
            int stepnumber,
            String stepname,
            String programname)
    {
        JobStepProgram(Smf30Record r30)
        {
            this(
                    r30.identificationSection().smf30jbn(),
                    r30.identificationSection().smf30stn(),
                    r30.identificationSection().smf30stm(),
                    r30.identificationSection().smf30pgm());
        }
    }
}
