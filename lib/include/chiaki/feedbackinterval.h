#ifndef CHIAKI_FEEDBACKINTERVAL_H
#define CHIAKI_FEEDBACKINTERVAL_H
#include <stdbool.h>
static inline unsigned int chiaki_feedback_local_interval(bool eligible, unsigned int requested)
{ return eligible && requested == 1 ? 1u : 4u; }
#endif
