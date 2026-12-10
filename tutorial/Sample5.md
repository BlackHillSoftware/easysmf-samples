## Sample 5: Repeating Record Sections

[Sample 5 Source Code: sample5.java](./src/main/java/Sample5.java)

When a section in a SMF record can be repeated, the sections will be returned in a `List<T>`.
Sometimes a record will have no instances of a particular section - in that case an empty list is returned. 

Sample 5 shows how to get multiple sections from a record and generate a report based on the SMF type 30 EXCP Section.

The report lists job steps with a STEPLIB entry in the EXCP sections.
The program ignores jobs where the job name begins with the userid.
Each combination of Jobname, Step Number, Step Name and Program Name is listed only once.

(This sample is used to demonstrate various techniques. It is not intended to imply that there is any problem with jobs using a STEPLIB.)

### Processing the Data

Reading the data is done in the same way as [Sample 1](Sample1.md).

There is an additional filtering step to ignore any jobs where the job name starts with the userid:

```
if (!r30.identificationSection().smf30jbn()
    .startsWith(r30.identificationSection().smf30rud()))
{
    ...
}
```

Then we loop over the EXCP Sections:
```
for (ExcpSection excp : r30.excpSections())
{
   ...
}
```
If the record does not have any EXCP sections the excpSections() method returns an empty list. We don't have to specifically check for that - it just means the loop will be processed zero times.

For each EXCP section, we check whether the DDNAME is "STEPLIB". If it is we attempt to add an entry to the Job-Step-Program Set. If there is a duplicate entry the add(...) method returns false and the entry isn't added, we can just ignore that.

```
if (excp.smf30ddn().equals("STEPLIB"))
{
    jobStepPrograms.add(new JobStepProgram(r30));    
}
```

#### Recognising Duplicates

We collect the entries in a `HashSet<JobStepProgram>`. The record's generated `equals()` method compares all four components, and its generated `hashCode()` uses those same components. If two STEPLIB entries have the same job name, step number, step name, and program name, the set keeps one report entry.

```java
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
```

A record can also serve as a `HashMap` key when grouping by several fields. [Sample 4](./Sample4.md) groups by a single program name.

### Producing the Output

The stream uses the record's generated accessors to sort by job name, step number, step name, and program name before printing.
```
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
```

[Sample 5 Source Code: sample5.java](./src/main/java/Sample5.java)