"""Format GitHub's generated Markdown for an Android beta release."""

import re
import sys

notes = sys.stdin.read()
handle = r"@rahat-devolic(?![\w-])"
# GitHub writes change entries as "<title> by @author in <PR link>".
notes = re.sub(r" by " + handle + r"(?= in https://github\.com/)", "", notes, flags=re.I)
# Keep first-contribution entries and their links, too.
notes = re.sub(r"(?<![\w.+-])" + handle, "a contributor", notes, flags=re.I)

print("Install the attached Android beta APK.\n")
print(notes.rstrip())
