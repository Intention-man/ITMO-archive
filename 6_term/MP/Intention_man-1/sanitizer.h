#pragma once

#include <pthread.h>

extern "C" {
int pthread_mutex_lock(pthread_mutex_t *__mutex) noexcept;
int pthread_mutex_unlock(pthread_mutex_t *__mutex) noexcept;
}
