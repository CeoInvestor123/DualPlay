#include <assert.h>
#include <chiaki/gkcryptwindow.h>
#include <chiaki/reorderdeadline.h>

int main(void)
{
	assert(chiaki_gkcrypt_retain_floor(1000, 512) == 488);
	assert(chiaki_gkcrypt_pos_retained(600000, 1000000, 512u * 1024u));
	assert(!chiaki_gkcrypt_pos_retained(1000, 1000000, 512u * 1024u));
	assert(chiaki_gkcrypt_skip_min(1000000, 512u * 1024u, 0x1000) == ((1000000 - 512u * 1024u) / 0x1000) * 0x1000);
	assert(chiaki_video_reorder_away_wait_us(4000) == 20000);
	assert(chiaki_video_reorder_away_wait_us(16000) == 24000);
	assert(chiaki_video_reorder_away_wait_us(40000) == 30000);
	return 0;
}
