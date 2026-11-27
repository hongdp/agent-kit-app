     .global blob
     .global blob_size
     .section .rodata
 blob:
 #if defined __i686__
     .incbin "tagkit-bootstrap-i686.zip"
 #elif defined __x86_64__
     .incbin "tagkit-bootstrap-x86_64.zip"
 #elif defined __aarch64__
     .incbin "tagkit-bootstrap-aarch64.zip"
 #elif defined __arm__
     .incbin "tagkit-bootstrap-arm.zip"
 #else
 # error Unsupported arch
 #endif
 1:
 blob_size:
     .int 1b - blob
