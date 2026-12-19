package org.jarscanner.ide;

   
                                                                                     
                                                                   
   
public interface Plugin {
    String name();

    default String about() { return ""; }

    void run(Workspace workspace) throws Exception;
}
