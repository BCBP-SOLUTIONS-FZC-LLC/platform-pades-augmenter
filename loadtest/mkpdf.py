#!/usr/bin/env python3
"""Make a valid, unsigned, single-page PDF of roughly the requested size (a random-bytes stream object).
usage: mkpdf.py <megabytes> <out.pdf>"""
import os, sys
mb, out = float(sys.argv[1]), sys.argv[2]
pad = os.urandom(int(mb * 1024 * 1024))
objs = [
    b"<< /Type /Catalog /Pages 2 0 R >>",
    b"<< /Type /Pages /Kids [3 0 R] /Count 1 >>",
    b"<< /Type /Page /Parent 2 0 R /MediaBox [0 0 595 842] /Contents 4 0 R /Resources << /Font << /F1 5 0 R >> >> >>",
    b"<< /Length %d >>\nstream\nBT /F1 18 Tf 72 760 Td (Load test document) Tj ET\nendstream" % 52,
    b"<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>",
    b"<< /Type /EmbeddedFile /Length %d >>\nstream\n" % len(pad) + pad + b"\nendstream",
]
buf = bytearray(b"%PDF-1.7\n%\xe2\xe3\xcf\xd3\n")
offs = []
for i, o in enumerate(objs, 1):
    offs.append(len(buf)); buf += b"%d 0 obj\n" % i + o + b"\nendobj\n"
x = len(buf)
buf += b"xref\n0 %d\n0000000000 65535 f \n" % (len(objs) + 1)
for o in offs: buf += b"%010d 00000 n \n" % o
buf += b"trailer\n<< /Size %d /Root 1 0 R >>\nstartxref\n%d\n%%%%EOF\n" % (len(objs) + 1, x)
open(out, "wb").write(buf)
