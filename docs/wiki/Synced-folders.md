# Synced folders

A folder on the PC and one on the phone stay the same, without anybody having to think of it. You find this on the PC under *Files*, *Synced
folders*.

<img src="pictures/pc-sync.webp" width="720" alt="Synced folders">

## Set it up

Choose a folder on each side, and the direction:

| Direction | What happens |
|---|---|
| **To this PC** | What is new on the phone comes here. For screenshots or recordings, for example |
| **To the phone** | What is new here goes to the phone. For music |
| **Both ways** | For documents that you work on at both |

**Look for changes** decides how often the phone is asked, or **Only when asked**. Changes on the PC are noticed at once. *Sync now* does it
right away. Everything only happens while both are connected.

## What if…

**…a file was changed on both sides?** Both are kept. The newer one keeps the name, and the older one lies next to it under another one.

**…a file is deleted?** You decide. **Also delete on the other side** deletes it there as well, into the trash. When this is off, it stays.

**…a whole folder is suddenly empty?** For example, because a memory card is missing. Symbolon then stops and asks before it deletes anything on the
other side.

## Leave something out

Under *Leave out* are ready choices for temporary files, version control and programming. You can also write your own patterns, one in each
line, as in a `.gitignore`:

```
*.tmp
/Private/
!important.tmp
```

**Stop syncing** only ends the connection between the two folders. The files stay where they are, on both sides.

> A synced folder is not a backup. What you delete or break on one side is soon deleted or broken on the other.
