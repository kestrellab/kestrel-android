// SPDX-License-Identifier: GPL-3.0-or-later
// Kestrel Lab: n3ds-crypto includes <sys/mount.h> for statfs, as on Apple's systems; on Android and Linux statfs is in
// <sys/vfs.h>. Only the free-space check uses it.
#ifndef KESTREL_SYS_MOUNT_SHIM_H
#define KESTREL_SYS_MOUNT_SHIM_H
#include <sys/vfs.h>
#endif
