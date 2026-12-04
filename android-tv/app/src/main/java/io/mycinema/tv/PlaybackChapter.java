package io.mycinema.tv;

/** Chapter timestamp on the current media's timeline, in milliseconds. */
final class PlaybackChapter {
    final long start;
    final String title;

    PlaybackChapter(long start,String title){
        this.start=start;
        this.title=title==null?"":title.replace('\n',' ').replace('\r',' ').trim();
    }
}
